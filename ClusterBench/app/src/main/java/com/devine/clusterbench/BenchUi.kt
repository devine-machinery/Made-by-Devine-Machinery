package com.devine.clusterbench

import android.os.Build
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.*
import java.util.Locale

object BenchUi {
    @JvmStatic fun attach(activity: MainActivity) {
        activity.enableEdgeToEdge()
        activity.setContent {
            val controller=remember { ThemeController(ColorSchemeMode.System) }
            MiuixTheme(controller=controller) { Screen(activity) }
        }
    }
}

private fun JSONObject.num(key:String)=optDouble(key,Double.NaN)
private fun fmt(n:Double)=if(n.isFinite()) String.format(Locale.US,"%.2f",n) else "N/A"
private fun unit(mode:Int)=when(mode){in 2..5->"MB/s";in 6..9->"Mloads/s";10->"MMAC/s";11->"Msamples/s";12->"Mpaths/s";else->"Munit/s"}
private fun efficiencyUnit(mode:Int)=unit(mode).replace("/s","/J")

@Composable private fun Panel(content:@Composable ColumnScope.()->Unit) {
    Card(modifier=Modifier.fillMaxWidth(),insideMargin=PaddingValues(16.dp)) {
        Column(verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}
@Composable private fun Heading(s:String) { Text(s,fontSize=20.sp) }
@Composable private fun Line(s:String) { Text(s,fontSize=14.sp) }
@Composable private fun Choice(title:String,options:List<String>,selected:Int,enabled:Boolean,onSelect:(Int)->Unit) {
    Line(title)
    options.forEachIndexed { index, label ->
        TextButton(text=(if(index==selected) "●  " else "○  ")+label, onClick={onSelect(index)}, enabled=enabled,modifier=Modifier.fillMaxWidth())
    }
}

@Composable private fun Screen(a:MainActivity) {
    val topology=remember(a){a.groups().joinToString("\n"){it.name+" · "+it.cpus.joinToString(", ")}}
    var selected by remember { mutableStateOf(setOf(0)) }
    var mode by remember { mutableIntStateOf(0) }
    var history by remember { mutableStateOf(a.history.toList()) }
    var past by remember { mutableStateOf<JSONObject?>(null) }
    var log by remember { mutableStateOf(a.logs.toList()) }
    var progress by remember { mutableStateOf(0f) }
    var rt by remember { mutableStateOf(a.rtStatus) }
    var duration by remember { mutableIntStateOf(1) }
    var scope by remember { mutableIntStateOf(0) }
    var phase by remember { mutableStateOf(a.phase) }
    var busy by remember { mutableStateOf(a.running) }
    var diagnostics by remember { mutableStateOf(a.diagnostics) }
    var trace by remember { mutableStateOf(a.liveTrace.toList()) }
    var results by remember { mutableStateOf(a.summaries.toList()) }
    var tab by remember { mutableIntStateOf(0) }
    LaunchedEffect(a) {
        while(true) {
            phase=a.phase;busy=a.running;diagnostics=a.diagnostics
            trace=a.liveTrace.toList();results=a.summaries.toList();history=a.history.toList();log=a.logs.toList();mode=a.activeMode;rt=a.rtStatus;progress=if(a.planned>0)((a.completed+a.fraction)/a.planned).toFloat().coerceIn(0f,1f) else 0f
            delay(1000)
        }
    }
    Scaffold(topBar={SmallTopAppBar(title="ClusterBench 0.3")}) { padding ->
        LazyColumn(modifier=Modifier.fillMaxSize().padding(padding), contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {
                Panel {
                    Text("DEVINE / PERFORMANCE LAB",fontSize=12.sp)
                    Text(Build.MODEL,fontSize=30.sp)
                    Line(if(Build.VERSION.SDK_INT>=31) Build.SOC_MODEL else Build.HARDWARE)
                    Line(topology)
                }
            }
            item {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.fillMaxWidth()) {
                    TextButton(text="Test",onClick={tab=0},modifier=Modifier.weight(1f))
                    TextButton(text="Live",onClick={tab=1},modifier=Modifier.weight(1f))
                    TextButton(text="Results",onClick={tab=2;past=null},modifier=Modifier.weight(1f))
                    TextButton(text="History",onClick={tab=3},modifier=Modifier.weight(1f))
                }
            }
            item {
                Panel {
                    Heading(phase)
                    val accent=MiuixTheme.colorScheme.primary
                    Canvas(Modifier.fillMaxWidth().height(8.dp)){drawRect(Color.Gray.copy(alpha=.2f));drawRect(accent,size=androidx.compose.ui.geometry.Size(size.width*progress,size.height))}
                    Line("${a.completed} / ${a.planned} repeats · ${(progress*100).toInt()}%")
                    if(busy) TextButton(text="Stop",onClick={a.stopRun()},modifier=Modifier.fillMaxWidth())
                    else TextButton(text="Start benchmark",enabled=selected.isNotEmpty(),onClick={a.launch(selected.sorted().toIntArray(),listOf(10,20,30)[duration],scope);busy=true;tab=1},modifier=Modifier.fillMaxWidth())
                    if(!busy && results.isNotEmpty()) TextButton(text="Export JSON",onClick={a.export()},modifier=Modifier.fillMaxWidth())
                }
            }
            if(tab==0) {
                item {
                    Panel {
                        Heading("Workload")
                        Line("Select any workloads · "+selected.size+" selected")
                        MainActivity.MODES.forEachIndexed { index,name -> TextButton(text=(if(index in selected) "✓  " else "○  ")+name,enabled=!busy&&(index!=12||rt.startsWith("Available")),onClick={selected=if(index in selected)selected-index else selected+index},modifier=Modifier.fillMaxWidth()) }
                        Line("GPU: "+rt)
                        Line("INT8: "+if(MainActivity.dotSupported()) "ARM SDOT available" else "portable fallback")
                    }
                }
                item {
                    Panel {
                        Heading("Protocol")
                        Choice("Duration per repeat",listOf("10 s","20 s","30 s"),duration,!busy){duration=it}
                        Choice("CPU selection",listOf("Clusters + all","Each core","Clusters + each core"),scope,!busy){scope=it}
                        Line("3 repeats; 15–45 s idle stability check per repeat. Long suites may take several minutes. Unplug charger and keep brightness fixed.")
                        Line("Memory footprints are probes, not verified L1/L2/L3/DRAM boundaries.")
                    }
                }
            }
            if(tab==1) {
                item { Panel { Heading("Live log");log.takeLast(15).forEach{Line(it)} } }
                item { Panel { Heading("DVFS · frequency policies");val policies=remember(a){a.groups().filter{it.name!="All allowed CPUs"}};policies.forEach{group->Line(group.name);val points=trace.mapNotNull{p->val ids=p.optJSONArray("all_cpus")?:return@mapNotNull null;val hz=p.optJSONArray("all_khz")?:return@mapNotNull null;val values=(0 until ids.length()).filter{ids.optInt(it) in group.cpus}.map{hz.optLong(it)}.filter{it>0};if(values.isEmpty())null else JSONObject().put("t",p.num("t")).put("f",values.average()/1000.0)};Plot(points,"t","f",false)};Line("Sampled CPUFreq; no frequency locking.") } }
                item { Panel { Heading("Live power · W"); Plot(trace,"t","watts",false); Line("Last: "+fmt(trace.lastOrNull()?.num("watts")?:Double.NaN)+" W") } }
                item { Panel { Heading("Live throughput · "+unit(mode));Plot(trace,"t","rate",false) } }
                item { Panel { Heading("CPU frequency · MHz");Plot(trace,"t","mhz",false);Line(trace.lastOrNull()?.optJSONArray("cpu_khz")?.toString()?:"Unavailable");Line("Per selected CPU, kHz (0 = unavailable)") } }
                item { Panel { Heading("Observed DVFS efficiency");Plot(trace,"mhz","efficiency",true);Line("X: mean sampled MHz; Y: incremental efficiency. No frequency lock; gauge lag can distort points.") } }
            }
            if(tab==3) {
                item { Panel { Heading("Saved sessions");TextButton(text="Import JSON",enabled=!busy,onClick={a.chooseImport()},modifier=Modifier.fillMaxWidth());if(history.isEmpty())Line("No saved sessions") } }
                items(history){ h -> Panel { Heading(h.optString("device")+" · "+h.optString("version"));Line((if(h.optString("timestamp_kind")=="imported_at")"Imported: " else "")+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(h.optLong("timestamp"))));Line("${h.optJSONArray("results")?.length()?:0} results · "+h.optString("status"));TextButton(text="Open results",onClick={past=h;tab=2},modifier=Modifier.fillMaxWidth());TextButton(text="Export session",onClick={a.shareSession(h)},modifier=Modifier.fillMaxWidth()) } }
            }
            if(tab==2) {
                val displayed=if(past==null)results else (past?.optJSONArray("results")?.let{arr->(0 until arr.length()).mapNotNull{arr.optJSONObject(it)}}?:emptyList())
                if(past!=null)item { Panel { Heading("Archived · "+past?.optString("version"));Line("Workload versions may not be comparable");TextButton(text="Back to current results",onClick={past=null},modifier=Modifier.fillMaxWidth()) } }
                items(displayed) { r ->
                    val m=r.optInt("mode",-1)
                    Panel {
                        Heading(r.optString("group")+" · "+(MainActivity.MODES.getOrNull(m)?:r.optString("workload","Legacy test")))
                        Text(fmt(r.num("eff"))+" "+efficiencyUnit(m),fontSize=26.sp)
                        Line("Throughput: "+fmt(r.num("rate"))+" "+unit(m)+" / median")
                        if(m!=12)Line("Per core: "+fmt(r.num("rate")/(r.optJSONArray("cpus")?.length()?:1).coerceAtLeast(1))+" "+unit(m))
                        if(m in 6..9)Line("Dependent load latency: "+fmt(r.num("latency_ns"))+" ns")
                        Line("Range: "+fmt(r.num("rate_min"))+" – "+fmt(r.num("rate_max")))
                        Line("Device: "+fmt(r.num("device_w"))+" W · Idle: "+fmt(r.num("idle_w"))+" W")
                        Line("Increment: "+fmt(r.num("delta_w"))+" W · Gross: "+fmt(r.num("gross_eff"))+" "+efficiencyUnit(m))
                        Line("Frequency: "+fmt(r.num("mhz"))+" MHz · Valid efficiency: "+r.optInt("valid_eff_repeats")+"/"+r.optInt("repeats",3))
                        Line("Battery: "+fmt(r.num("temp_end"))+" °C")
                        val runs=r.optJSONArray("runs")
                        val points=buildList<JSONObject>{
                            if(runs!=null) for(i in 0 until runs.length()){
                                val series=runs.optJSONObject(i)?.optJSONArray("trace")?:continue
                                for(k in 0 until series.length())series.optJSONObject(k)?.let{add(it)}
                            }
                        }
                        Plot(points,"mhz","efficiency",true)
                        if(runs!=null)for(i in 0 until runs.length()){val run=runs.optJSONObject(i)?:continue;val series=run.optJSONArray("trace")?:continue;val pts=(0 until series.length()).mapNotNull{series.optJSONObject(it)};Line("Repeat "+(i+1)+" · "+fmt(run.num("rate"))+" "+unit(m));Plot(pts,"t","watts",false);Plot(pts,"t","rate",false)}
                    }
                }
            }
            item {
                Panel {
                    Heading("Power diagnostics")
                    Line(diagnostics)
                    TextButton(text="Refresh",onClick={a.refreshDiagnostics();diagnostics=a.diagnostics},enabled=!busy,modifier=Modifier.fillMaxWidth())
                    Line("Source: "+a.currentSource.ifEmpty{"Not selected"})
                }
            }
        }
    }
}

@Composable private fun Plot(points:List<JSONObject>,xKey:String,yKey:String,scatter:Boolean) {
    val xy=points.map{it.num(xKey) to it.num(yKey)}.filter{it.first.isFinite()&&it.second.isFinite()}
    if(xy.isEmpty()){Line("No valid samples");return}
    val minX=xy.minOf{it.first};val maxX=xy.maxOf{it.first}
    val minY=if(scatter)xy.minOf{it.second} else minOf(0.0,xy.minOf{it.second})
    val maxY=xy.maxOf{it.second}
    val accent=MiuixTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(132.dp)) {
        val left=8.dp.toPx();val right=size.width-left;val top=8.dp.toPx();val bottom=size.height-top
        for(i in 0..4){val y=top+(bottom-top)*i/4;drawLine(Color.Gray.copy(alpha=.2f),Offset(left,y),Offset(right,y),1.dp.toPx())}
        val coords=xy.map{(x,y)->Offset(left+((x-minX)/(maxX-minX).coerceAtLeast(.0001)).toFloat()*(right-left),bottom-((y-minY)/(maxY-minY).coerceAtLeast(.0001)).toFloat()*(bottom-top))}
        if(!scatter) coords.zipWithNext().forEach{(p,q)->drawLine(accent,p,q,2.dp.toPx())}
        coords.forEach{drawCircle(accent,if(scatter)3.dp.toPx() else 2.dp.toPx(),it)}
    }
    Line("X "+fmt(minX)+" – "+fmt(maxX)+"   ·   Y "+fmt(minY)+" – "+fmt(maxY))
}
