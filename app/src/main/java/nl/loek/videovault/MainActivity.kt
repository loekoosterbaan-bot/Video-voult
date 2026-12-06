package nl.loek.videovault

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowManager
import android.widget.*
import android.graphics.drawable.GradientDrawable
import androidx.documentfile.provider.DocumentFile
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.ffmpeg.FFmpeg
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {
    companion object { const val CHANNEL = "https://www.youtube.com/@loekoosterbaan9024" }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var items: LinearLayout
    private lateinit var status: TextView
    private lateinit var count: TextView
    private lateinit var input: EditText
    private lateinit var progress: ProgressBar
    private lateinit var archive: File
    private val actions = mutableListOf<Button>()
    @Volatile private var busy = false
    @Volatile private var downloading = false
    @Volatile private var stopRequested = false
    private val processId = "videovault-download"
    private val bg = Color.rgb(15,23,40)
    private val panel = Color.rgb(31,43,66)
    private val mint = Color.rgb(86,225,187)
    private val white = Color.rgb(238,244,251)
    private val muted = Color.rgb(165,183,206)
    private fun dp(v:Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(color:Int): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadius=dp(14).toFloat() }
    private fun label(s:String, size:Float=15f, color:Int=white) = TextView(this).apply { text=s; textSize=size; setTextColor(color); setPadding(0,dp(5),0,dp(5)) }
    private fun button(parent:LinearLayout, title:String, primary:Boolean=false, lock:Boolean=true, action:()->Unit): Button {
        val b=Button(this).apply { text=title; isAllCaps=false; textSize=15f; setTextColor(if(primary) bg else white); background=shape(if(primary) mint else panel); setOnClickListener{action()} }
        parent.addView(b, LinearLayout.LayoutParams(-1,dp(50)).apply { topMargin=dp(8) })
        if(lock) actions.add(b)
        return b
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor=bg; window.navigationBarColor=bg
        archive=File(getExternalFilesDir(null) ?: filesDir,"VideoVault").apply { mkdirs() }
        val scroll=ScrollView(this).apply { setBackgroundColor(bg); isFillViewport=true }
        root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(22),dp(20),dp(24)) }
        scroll.addView(root); setContentView(scroll)
        root.addView(label("VIDEOVAULT", 13f,mint).apply{typeface=Typeface.DEFAULT_BOLD})
        root.addView(label("Jouw video's. Voor altijd.",29f).apply{typeface=Typeface.DEFAULT_BOLD})
        root.addView(label("Bewaar je eigen kanaal, Shorts en bestanden offline.",15f,muted))
        count=label("",20f); root.addView(count)
        root.addView(label("YouTube-kanaal of videolink",15f,muted))
        input=EditText(this).apply { setSingleLine(true); setTextColor(white); setHintTextColor(muted); setText(CHANNEL); textSize=14f; setPadding(dp(12),dp(10),dp(12),dp(10)); background=shape(panel); inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        root.addView(input,LinearLayout.LayoutParams(-1,dp(54)))
        button(root,"Archiveer alle video's en Shorts",true){ startDownload() }
        button(root,"Voeg MP4-bestanden toe"){ if(!busy) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type="video/mp4"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true); addCategory(Intent.CATEGORY_OPENABLE) },11) }
        button(root,"Open YouTube Studio (privévideo's)"){ startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://studio.youtube.com/"))) }
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;visibility=View.GONE}; root.addView(progress)
        status=label("Klaar om te archiveren.",14f,muted); root.addView(status)
        button(root,"Stop download",lock=false){ if(downloading){stopRequested=true; YoutubeDL.destroyProcessById(processId); status.text="Download wordt gestopt…"} }
        button(root,"Exporteren naar een map"){ if(!busy) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),12) }
        button(root,"Exporteren als ZIP"){ if(!busy) startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { type="application/zip"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_TITLE,"VideoVault.zip") },13) }
        root.addView(label("Mijn archief",23f).apply{typeface=Typeface.DEFAULT_BOLD})
        items=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}; root.addView(items)
        refresh(); handleShare(intent)
    }
    private fun refresh(){
        actions.removeAll { it.parent == null || (it.parent as? LinearLayout)?.parent == items }
        items.removeAllViews()
        val files=videos(); count.text="${files.size} video's • %.1f MB".format(files.sumOf{it.length()}/1048576.0)
        if(files.isEmpty()) items.addView(label("Nog geen opgeslagen video's.",14f,muted))
        for(file in files){
            val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(12));background=shape(panel)}
            items.addView(card,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
            card.addView(label(file.nameWithoutExtension,17f))
            card.addView(label("%.1f MB".format(file.length()/1048576.0),13f,muted))
            button(card,"Afspelen",lock=false){play(file)}
            button(card,"Verwijderen",lock=false){ if(!busy) AlertDialog.Builder(this).setTitle("Video verwijderen?").setMessage(file.name).setNegativeButton("Annuleren",null).setPositiveButton("Verwijderen"){_,_->file.delete();refresh()}.show() }
        }
    }
    private fun videos()=archive.listFiles()?.filter{it.isFile&&it.extension.equals("mp4",true)}?.sortedBy{it.name.lowercase()} ?: emptyList()
    private fun exportFiles()=archive.listFiles()?.filter{it.isFile&&(it.extension.equals("mp4",true)||it.name.endsWith(".info.json")||it.extension in listOf("jpg","jpeg","png","webp","description"))}?.sortedBy{it.name} ?: emptyList()
    private fun runTask(message:String, task:()->String){
        if(busy){status.text="Er loopt al een taak.";return}
        busy=true; actions.forEach{it.isEnabled=false}; progress.visibility=View.VISIBLE; progress.isIndeterminate=true;status.text=message
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        worker.execute{
            val result=try{task()}catch(e:Exception){"Niet voltooid: ${e.message?.takeLast(1200) ?: e.javaClass.simpleName}"}
            runOnUiThread{busy=false;downloading=false;actions.forEach{it.isEnabled=true};progress.visibility=View.GONE;window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);status.text=result;refresh()}
        }
    }
    private fun urlList(raw:String):List<String>{
        val u=Uri.parse(raw.trim()); require(u.scheme=="https" && u.host?.lowercase() in listOf("youtube.com","www.youtube.com","m.youtube.com","youtu.be")){"Gebruik een geldige HTTPS YouTube-link."}
        val seg=u.pathSegments
        if(u.host!="youtu.be" && seg.isNotEmpty() && (seg[0].startsWith("@") || seg[0] in listOf("channel","c","user"))){
            val n=if(seg[0].startsWith("@")) 1 else 2;require(seg.size>=n){"Ongeldige kanaallink."}
            val base="https://www.youtube.com/"+seg.take(n).joinToString("/")
            return listOf(base+"/videos",base+"/shorts",base+"/streams")
        }
        return listOf(raw.trim())
    }
    private fun startDownload(){
        if(busy)return
        val urls=try{urlList(input.text.toString())}catch(e:Exception){status.text=e.message;return}
        AlertDialog.Builder(this).setTitle("Je eigen video's archiveren").setMessage("Download alleen video's die je bezit of waarvoor je toestemming hebt. Privévideo's zijn niet bereikbaar met alleen een link. Houd de app open tijdens het downloaden.").setNegativeButton("Annuleren",null).setPositiveButton("Start"){_,_->
            stopRequested=false;downloading=true
            runTask("Download voorbereiden…"){
                YoutubeDL.init(applicationContext); FFmpeg.init(applicationContext)
                val before=videos().size; val errors=mutableListOf<String>()
                for((index,url) in urls.withIndex()){
                    if(stopRequested)break
                    runOnUiThread{status.text="Bron ${index+1}/${urls.size}: video's zoeken…";progress.isIndeterminate=true}
                    val request=YoutubeDLRequest(url).apply{
                        addOption("--format","bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                        addOption("--merge-output-format","mp4")
                        addOption("--recode-video","mp4")
                        addOption("--output",File(archive,"%(title).120B [%(id)s].%(ext)s").absolutePath)
                        addOption("--download-archive",File(archive,"downloaded.txt").absolutePath)
                        addOption("--write-info-json");addOption("--write-thumbnail");addOption("--no-mtime");addOption("--windows-filenames");addOption("--continue");addOption("--no-overwrites");addOption("--no-abort-on-error");addOption("--newline")
                        addOption("--match-filter","!is_live")
                    }
                    try{YoutubeDL.execute(request,processId,false){p,eta,line->runOnUiThread{progress.isIndeterminate=p<0; if(p>=0)progress.progress=p.toInt().coerceIn(0,100);status.text="Bron ${index+1}/${urls.size}\n${line.takeLast(250)}"}}}catch(e:Exception){if(!stopRequested)errors.add("Bron ${index+1}: ${e.message?.takeLast(400)}")}
                }
                val added=videos().size-before
                when {stopRequested->"Gestopt. $added nieuwe MP4-bestanden.";errors.isNotEmpty()->"$added nieuwe MP4-bestanden. Niet alle bronnen voltooid:\n${errors.joinToString("\n")}";else->"Downloadronde voltooid: $added nieuwe MP4-bestanden. Controleer het archief op volledigheid."}
            }
        }.show()
    }
    private fun play(file:File){
        val v=VideoView(this); val controller=MediaController(this);controller.setAnchorView(v);v.setMediaController(controller)
        val d=AlertDialog.Builder(this).setTitle(file.nameWithoutExtension).setView(v).setPositiveButton("Sluiten",null).create()
        d.setOnDismissListener{v.stopPlayback()};d.show();v.layoutParams.height=dp(250);v.setVideoURI(Uri.fromFile(file));v.start()
    }
    private fun safeName(s:String)=s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"),"_").trim().take(100).ifBlank{"Video"}
    private fun importVideos(uris:List<Uri>){
        if(uris.isEmpty())return
        runTask("Bestanden importeren…"){
            var added=0;val errors=mutableListOf<String>()
            for(u in uris){
                try{
                    val original=contentResolver.query(u,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null} ?: "Video.mp4"
                    require(original.endsWith(".mp4",true)||contentResolver.getType(u)=="video/mp4"){"Alleen MP4-bestanden worden geïmporteerd: $original"}
                    val base=safeName(original.substringBeforeLast('.'));var f=File(archive,"$base.mp4");var n=2;while(f.exists()){f=File(archive,"$base ($n).mp4");n++}
                    val temp=File(archive,f.name+".importing")
                    try{contentResolver.openInputStream(u)?.use{src->temp.outputStream().use{src.copyTo(it)}} ?: error("Bestand kan niet worden geopend");check(temp.length()>0&&temp.renameTo(f)){"Opslaan mislukt"};added++}finally{temp.delete()}
                }catch(e:Exception){errors.add(e.message?:"Import mislukt")}
            }
            "$added MP4-bestanden toegevoegd."+if(errors.isEmpty())"" else "\n${errors.joinToString("\n")}"
        }
    }
    private fun exportFolder(uri:Uri){runTask("Archief kopiëren…"){
        val parent=DocumentFile.fromTreeUri(this,uri)?:error("Map niet beschikbaar")
        val dir=parent.createDirectory("VideoVault-${System.currentTimeMillis()}")?:error("Map maken mislukt")
        val files=exportFiles();for(f in files){val mime=if(f.extension=="mp4")"video/mp4" else if(f.extension=="json")"application/json" else "application/octet-stream";val dest=dir.createFile(mime,f.name)?:error("Kan ${f.name} niet aanmaken");contentResolver.openOutputStream(dest.uri)?.use{out->f.inputStream().use{it.copyTo(out)}}?:error("Kan bestand niet schrijven")};"${files.size} bestanden geëxporteerd naar ${dir.name}."
    }}
    private fun exportZip(uri:Uri){runTask("ZIP maken…"){
        val files=exportFiles();val out=contentResolver.openOutputStream(uri)?:error("ZIP kan niet worden geopend")
        ZipOutputStream(out).use{zip->zip.setLevel(0);for(f in files){zip.putNextEntry(ZipEntry("VideoVault/${f.name}"));f.inputStream().use{it.copyTo(zip)};zip.closeEntry()}};"${files.size} bestanden geëxporteerd als ZIP."
    }}
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){super.onActivityResult(requestCode,resultCode,data);if(resultCode!=RESULT_OK||data==null)return;when(requestCode){11->{val uris=data.clipData?.let{c->(0 until c.itemCount).map{c.getItemAt(it).uri}}?:listOfNotNull(data.data);importVideos(uris)};12->data.data?.let{exportFolder(it)};13->data.data?.let{exportZip(it)}}}
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);handleShare(intent)}
    @Suppress("DEPRECATION") private fun handleShare(i:Intent?){if(i==null)return;when(i.action){Intent.ACTION_SEND->{if(i.type=="text/plain"){val text=i.getStringExtra(Intent.EXTRA_TEXT)?:return;val link=Regex("https://[^\\s]+").find(text)?.value?:text;input.setText(link);status.text="Link toegevoegd. Tik op Archiveren."}else{val u=i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM);if(u!=null)importVideos(listOf(u))}};Intent.ACTION_SEND_MULTIPLE->importVideos(i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?:emptyList())}}
}
