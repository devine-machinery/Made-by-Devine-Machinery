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
private fun unit(mode:Int)=if(mode>=2) "MB/s" else "Munit/s"
private fun efficiencyUnit(mode:Int)=if(mode>=2) "MB/J" else "Munit/J"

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
    var mode by remember { mutableIntStateOf(0) }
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
            trace=a.liveTrace.toList();results=a.summaries.toList()
            delay(1000)
        }
    }
    Scaffold(topBar={SmallTopAppBar(title="ClusterBench 0.2")}) { padding ->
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
                    TextButton(text="Results",onClick={tab=2},modifier=Modifier.weight(1f))
                }
            }
            item {
                Panel {
                    Heading(phase)
                    if(busy) TextButton(text="Stop",onClick={a.stopRun()},modifier=Modifier.fillMaxWidth())
                    else TextButton(text="Start benchmark",onClick={a.launch(mode,listOf(10,20,30)[duration],scope);busy=true;tab=1},modifier=Modifier.fillMaxWidth())
                    if(!busy && results.isNotEmpty()) TextButton(text="Export JSON",onClick={a.export()},modifier=Modifier.fillMaxWidth())
                }
            }
            if(tab==0) {
                item {
                    Panel {
                        Heading("Workload")
                        Choice("Compute / memory footprint",MainActivity.MODES.toList()+"Memory sweep (all 4 sizes)",mode,!busy){mode=it}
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
                item { Panel { Heading("Live power · W"); Plot(trace,"t","watts",false); Line("Last: "+fmt(trace.lastOrNull()?.num("watts")?:Double.NaN)+" W") } }
                item { Panel { Heading("Live throughput · "+unit(if(mode==6)2 else mode));Plot(trace,"t","rate",false) } }
                item { Panel { Heading("CPU frequency · MHz");Plot(trace,"t","mhz",false);Line(trace.lastOrNull()?.optJSONArray("cpu_khz")?.toString()?:"Unavailable");Line("Per selected CPU, kHz (0 = unavailable)") } }
                item { Panel { Heading("Observed DVFS efficiency");Plot(trace,"mhz","efficiency",true);Line("X: mean sampled MHz; Y: incremental efficiency. No frequency lock; gauge lag can distort points.") } }
            }
            if(tab==2) {
                items(results) { r ->
                    val m=r.optInt("mode")
                    Panel {
                        Heading(r.optString("group")+" · "+MainActivity.MODES[m])
                        Text(fmt(r.num("eff"))+" "+efficiencyUnit(m),fontSize=26.sp)
                        Line("Throughput: "+fmt(r.num("rate"))+" "+unit(m)+" / median")
                        Line("Per core: "+fmt(r.num("rate")/(r.optJSONArray("cpus")?.length()?:1))+" "+unit(m))
                        Line("Range: "+fmt(r.num("rate_min"))+" – "+fmt(r.num("rate_max")))
                        Line("Device: "+fmt(r.num("device_w"))+" W · Idle: "+fmt(r.num("idle_w"))+" W")
                        Line("Increment: "+fmt(r.num("delta_w"))+" W · Gross: "+fmt(r.num("gross_eff"))+" "+efficiencyUnit(m))
                        Line("Frequency: "+fmt(r.num("mhz"))+" MHz · Valid efficiency: "+r.optInt("valid_eff_repeats")+"/3")
                        Line("Battery: "+fmt(r.num("temp_end"))+" °C")
                        val runs=r.optJSONArray("runs")
                        val points=buildList<JSONObject>{
                            if(runs!=null) for(i in 0 until runs.length()){
                                val series=runs.optJSONObject(i)?.optJSONArray("trace")?:continue
                                for(k in 0 until series.length())series.optJSONObject(k)?.let{add(it)}
                            }
                        }
                        Plot(points,"mhz","efficiency",true)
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
