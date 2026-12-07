package devine.machinery.reverse

import android.os.Bundle
import android.net.Uri
import android.provider.OpenableColumns
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.clickable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.zip.ZipFile

class MainActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val theme=remember{ThemeController(ColorSchemeMode.System)}
            MiuixTheme(controller=theme){Workbench()}
        }
    }

    @Composable
    private fun Workbench() {
        val scope=rememberCoroutineScope()
        var project by remember{mutableStateOf<Project?>(null)}
        var selected by remember{mutableStateOf<Entry?>(null)}
        var klass by remember{mutableStateOf<String?>(null)}
        var lines by remember{mutableStateOf(emptyList<String>())}
        var bytes by remember{mutableStateOf<ByteArray?>(null)}
        var mode by remember{mutableStateOf("Overview")}
        var view by remember{mutableStateOf("Details")}
        var query by remember{mutableStateOf("")}
        var busy by remember{mutableStateOf(false)}
        var error by remember{mutableStateOf("")}
        var pending by remember{mutableStateOf<Pair<Project,Entry>?>(null)}
        fun runJob(block:suspend ()->Unit){
            if(busy)return
            busy=true;error=""
            scope.launch { try{block()}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:e.javaClass.simpleName}finally{busy=false} }
        }
        val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){ uri ->
            val target=pending;pending=null
            if(uri!=null && target!=null)runJob{
                withContext(Dispatchers.IO){
                    ZipFile(target.first.file).use{zip->
                        val entry=zip.getEntry(target.second.path)?:error("Missing entry")
                        contentResolver.openOutputStream(uri)?.use{out->zip.getInputStream(entry).use{Archive.copy(it,out,512L*1024*1024)}}?:error("Cannot open destination")
                    }
                }
            }
        }
        val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
            if(uri!=null)runJob{
                val opened=withContext(Dispatchers.IO){
                    val label=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}?:"Imported.apk"
                    val f=File.createTempFile("reverse-", ".apk",cacheDir)
                    try {
                        contentResolver.openInputStream(uri)?.use{input->f.outputStream().use{Archive.copy(input,it,1024L*1024*1024)}}?:error("Cannot read APK")
                        Archive.open(f,label)
                    } catch(e:Exception){f.delete();throw e}
                }
                project?.file?.delete()
                project=opened;selected=null;klass=null;bytes=null;lines=emptyList();query="";mode="Overview"
            }
        }
        fun select(e:Entry){
            val p=project?:return
            runJob{
                val (data,display)=withContext(Dispatchers.IO){
                    val d=Archive.read(p,e)
                    val result=when{
                        e.dex->Archive.classes(d)
                        e.elf->Binary.elf(d)
                        e.path.endsWith(".xml",true)&&d.size>2&&d[0]==3.toByte()->Binary.axml(d)
                        e.path.endsWith(".txt",true)||e.path.endsWith(".json",true)||e.path.endsWith(".xml",true)->String(d,Charsets.UTF_8).take(500000).lines()
                        else->Binary.hexDump(d)
                    }
                    d to result
                }
                selected=e;klass=null;bytes=data;lines=display;view=if(e.dex)"Classes" else "Details";query=""
            }
        }
        fun back(){
            if(busy)return
            if(klass!=null){val d=bytes?:return;runJob{lines=withContext(Dispatchers.IO){Archive.classes(d)};klass=null;view="Classes";query=""}}
            else {selected=null;bytes=null;lines=emptyList();query=""}
        }
        BackHandler(enabled=selected!=null){back()}
        Scaffold { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal=16.dp)){
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Text("DEVINE / REVERSE",fontSize=12.sp,color=MiuixTheme.colorScheme.primary)
                    Text("0.1",fontSize=12.sp)
                }
                Text(if(selected==null)"Reverse" else if(klass!=null)"Method explorer" else "Inspector",fontSize=34.sp)
                Spacer(Modifier.height(12.dp))
                if(busy)Text("Analyzing…")
                if(error.isNotBlank())Card(modifier=Modifier.fillMaxWidth()){Text(error,Modifier.padding(12.dp))}
                val p=project
                val e=selected
                if(p==null){
                    Card(modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Text("Open an APK",fontSize=25.sp)
                            Text("DEX • ELF • Rust indicators • Flutter • Resources")
                            Text("Static analysis on your device. No root or network required.")
                            TextButton(text="Choose APK",onClick={picker.launch(arrayOf("*/*"))},modifier=Modifier.fillMaxWidth(),enabled=!busy)
                        }
                    }
                } else if(e==null){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TextButton(text="Open another",onClick={picker.launch(arrayOf("*/*"))},enabled=!busy)
                        TextButton(text="Copy SHA-256",onClick={copyText(p.sha)},enabled=!busy)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        listOf("Overview","Files","DEX","Native","Flutter").forEach{ tab->
                            TextButton(text=if(mode==tab)"• "+tab else tab,onClick={mode=tab;query=""},enabled=!busy)
                        }
                    }
                    if(mode=="Overview"){
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)){
                            item{Card(modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                Text(p.name,fontSize=20.sp)
                                Text("%.2f MiB".format(p.file.length()/1048576.0))
                                Text(if(p.dex.isEmpty())"No DEX detected" else "DEX bytecode present")
                                Text(if(p.flutter)"Flutter assets detected" else "No Flutter assets detected")
                            }}}
                            item{Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Metric("FILES",p.entries.size.toString(),Modifier.weight(1f)){mode="Files"}
                                Metric("DEX",p.dex.size.toString(),Modifier.weight(1f)){mode="DEX"}
                                Metric("ELF",p.native.size.toString(),Modifier.weight(1f)){mode="Native"}
                            }}
                            item{Card(modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                Text("Manifest & integrity",fontSize=19.sp)
                                Text(p.sha,fontFamily=FontFamily.Monospace,fontSize=12.sp)
                                TextButton(text="Decode AndroidManifest.xml",onClick={p.entries.firstOrNull{it.path=="AndroidManifest.xml"}?.let{select(it)}},enabled=!busy)
                            }}}
                        }
                    } else {
                        TextField(value=query,onValueChange={query=it},label="Search archive",modifier=Modifier.fillMaxWidth())
                        val all=when(mode){"DEX"->p.dex;"Native"->p.native;"Flutter"->p.entries.filter{it.path.contains("flutter_assets")||it.path.endsWith("/libapp.so")};else->p.entries}
                        val filtered=remember(all,query){all.filter{it.path.contains(query,true)}}
                        Text(filtered.size.toString()+" entries",fontSize=12.sp)
                        LazyColumn(verticalArrangement=Arrangement.spacedBy(6.dp)){items(filtered){item->
                            Card(modifier=Modifier.fillMaxWidth().clickable(enabled=!busy){select(item)}){
                                Column(Modifier.padding(13.dp)){Text(item.path,fontSize=14.sp);Text(item.size.toString()+" B",fontSize=12.sp)}
                            }
                        }}
                    }
                } else {
                    Text(e.path,fontSize=13.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TextButton(text="Back",onClick={back()},enabled=!busy)
                        TextButton(text="Export",onClick={pending=p to e;exporter.launch(e.path.substringAfterLast('/'))},enabled=!busy)
                        TextButton(text="Copy view",onClick={copyText(lines.joinToString("\n").take(200000))},enabled=!busy)
                    }
                    if(!e.dex){
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            listOf("Details","Strings","Hex").forEach{tab->
                                TextButton(text=if(view==tab)"• "+tab else tab,enabled=!busy,onClick={
                                    if(tab=="Details")select(e)else{
                                        val d=bytes
                                        if(d!=null)runJob{lines=withContext(Dispatchers.IO){if(tab=="Strings")Binary.strings(d)else Binary.hexDump(d)};view=tab;query=""}
                                    }
                                })
                            }
                        }
                    }
                    klass?.let{Text(it,fontSize=13.sp)}
                    TextField(value=query,onValueChange={query=it},label="Search "+view.lowercase(),modifier=Modifier.fillMaxWidth())
                    val filtered=remember(lines,query){lines.filter{it.contains(query,true)}}
                    Text(filtered.size.toString()+" results • "+view,fontSize=12.sp)
                    LazyColumn(Modifier.weight(1f)){
                        items(filtered){line->
                            if(e.dex&&klass==null){
                                Text(line,Modifier.fillMaxWidth().clickable(enabled=!busy){
                                    val d=bytes
                                    if(d!=null)runJob{lines=withContext(Dispatchers.IO){Archive.code(d,line)};klass=line;query="";view="Instructions"}
                                }.padding(vertical=11.dp),fontSize=13.sp,fontFamily=FontFamily.Monospace)
                            }else{
                                SelectionContainer{Text(line,Modifier.fillMaxWidth().padding(vertical=3.dp),fontSize=12.sp,fontFamily=FontFamily.Monospace)}
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    @Composable
    private fun Metric(label:String,value:String,modifier:Modifier,onClick:()->Unit){
        Card(modifier=modifier.clickable(onClick=onClick)){
            Column(Modifier.padding(12.dp)){Text(label,fontSize=11.sp);Text(value,fontSize=27.sp)}
        }
    }
    private fun copyText(value:String){
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Devine Reverse",value))
    }
}
