package com.devine.clusterbench

import android.os.Build
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.animation.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.theme.*
import java.util.Locale
import java.text.DateFormat
import java.util.Date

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
private fun fmt(n:Double, digits:Int=2)=if(n.isFinite()) String.format(Locale.US,"%.${digits}f",n) else "N/A"
private fun unit(m:Int)=when(m){in 2..5->"MB/s";in 6..9->"Mloads/s";10->"MMAC/s";11->"Msamples/s";12->"Mpaths/s";14,16->"MMAC/s";15->"MFMA/s";17->"MFLOP/s";else->"Munit/s"}
private fun effUnit(m:Int)=unit(m).replace("/s","/J")
private fun rows(j:JSONObject?):List<JSONObject> {val a=j?.optJSONArray("results")?:return emptyList();return (0 until a.length()).mapNotNull{a.optJSONObject(it)}}
private fun points(j:JSONObject?,key:String):List<JSONObject>{val a=j?.optJSONArray(key)?:return emptyList();return (0 until a.length()).mapNotNull{a.optJSONObject(it)}}
private fun name(r:JSONObject):String=MainActivity.MODES.getOrNull(r.optInt("mode",-1))?:r.optString("workload","Legacy test")
private fun sessionLabel(r:JSONObject):String=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(r.optLong("timestamp")))+" · "+r.optString("soc")+" · "+fmt(r.num("score"),0)
@Composable private fun Panel(content:@Composable ColumnScope.()->Unit) {
    Card(modifier=Modifier.fillMaxWidth(),insideMargin=PaddingValues(18.dp)) {
        Column(verticalArrangement=Arrangement.spacedBy(9.dp),content=content)
    }
}
@Composable private fun Heading(s:String) { Text(s,fontSize=20.sp) }
@Composable private fun Line(s:String) { Text(s,fontSize=14.sp) }
@Composable private fun Action(label:String,enabled:Boolean=true,click:()->Unit){
    TextButton(text=label,onClick=click,enabled=enabled,modifier=Modifier.fillMaxWidth())
}
@Composable private fun Drop(title:String,options:List<String>,index:Int,onChange:(Int)->Unit){
    if(options.isNotEmpty())OverlayDropdownPreference(title=title,items=options,selectedIndex=index.coerceIn(0,options.lastIndex),onSelectedIndexChange=onChange,maxHeight=340.dp)
}
@Composable private fun Screen(a:MainActivity) {
    val topology=remember(a){a.groups().joinToString("\n"){it.name+" · "+it.cpus.joinToString(", ")}}
    val policies=remember(a){a.groups().filter{it.name!="All allowed CPUs"}}
    var update by remember { mutableStateOf(a.updateStatus) }
    var updateLink by remember { mutableStateOf(a.updateUrl) }
    var downloading by remember { mutableStateOf(a.updateDownloading) }
    var tab by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(a.running) }
    var phase by remember { mutableStateOf(a.phase) }
    var rt by remember { mutableStateOf(a.rtStatus) }
    var progress by remember { mutableStateOf(0f) }
    var log by remember { mutableStateOf(a.logs.toList()) }
    var trace by remember { mutableStateOf(a.liveTrace.toList()) }
    var report by remember { mutableStateOf(a.currentReport) }
    var history by remember { mutableStateOf(a.history.toList()) }
    var rank by remember { mutableStateOf(a.ranking.toList()) }
    var rankStatus by remember { mutableStateOf(a.rankingStatus) }
    var past by remember { mutableStateOf<JSONObject?>(null) }
    var histIndex by remember { mutableIntStateOf(0) }
    var graph by remember { mutableIntStateOf(0) }
    var resultIndex by remember { mutableIntStateOf(0) }
    var repeatIndex by remember { mutableIntStateOf(0) }
    var detailGraph by remember { mutableIntStateOf(0) }
    var logOpen by remember { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }
    var publicationPreview by remember { mutableStateOf(false) }
    val titles=listOf("Тест","Live","Отчёт","История","Топ")
    val icons=listOf(R.drawable.nav_chip,R.drawable.nav_live,R.drawable.nav_report,R.drawable.nav_history,R.drawable.nav_rank)
    LaunchedEffect(a) {
        while(true){
            val wasBusy=busy
            update=a.updateStatus;updateLink=a.updateUrl;downloading=a.updateDownloading;busy=a.running;phase=a.phase;rt=a.rtStatus;report=a.currentReport;history=a.history.toList()
            rank=a.ranking.toList();rankStatus=a.rankingStatus;log=a.logs.toList();trace=a.liveTrace.toList()
            progress=if(a.planned>0)((a.completed+a.fraction)/a.planned).toFloat().coerceIn(0f,1f) else 0f
            if(wasBusy&&!busy&&report!=null){past=null;resultIndex=0;repeatIndex=0;tab=2}
            delay(1000)
        }
    }
    Box(Modifier.fillMaxSize()){
        Scaffold(topBar={SmallTopAppBar(title="ClusterBench · "+titles[tab])}) { padding ->
            AnimatedContent(targetState=tab,transitionSpec={
                (fadeIn()+slideInHorizontally{it/12}) togetherWith (fadeOut()+slideOutHorizontally{-it/12})
            },label="screen",modifier=Modifier.fillMaxSize().padding(top=padding.calculateTopPadding()).clipToBounds()){ screen ->
            LazyColumn(modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(start=16.dp,end=16.dp,top=16.dp,bottom=116.dp+padding.calculateBottomPadding()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            if(screen==0){
                item { Panel {
                    Text("DEVINE / PERFORMANCE LAB",fontSize=12.sp)
                    Text(Build.MODEL,fontSize=30.sp)
                    Line(if(Build.VERSION.SDK_INT>=31) Build.SOC_MODEL else Build.HARDWARE)
                    Line("${MainActivity.allowedCpus().size} CPU · Vulkan · ARM64")
                    Action(if(diagnosticsOpen)"Скрыть устройство" else "Подробнее об устройстве"){diagnosticsOpen=!diagnosticsOpen}
                    if(diagnosticsOpen){Line(topology);Line(rt);Line(a.diagnostics);Action("Обновить датчики",!busy){a.refreshDiagnostics()}}
                } }
                item { Panel {
                    Heading("Комплексный тест")
                    Text("Max Performance",fontSize=28.sp)
                    Line("INT64 · FP32 · INT8 · атомная физика")
                    Line("Все доступные ядра · смешанный CPU stress · INT4/INT8/FP16/GEMM · память · Vulkan. Около 17–20 минут; лимиты ОС и термозащита сохраняются.")
                    Line("Отключи зарядку, оставь экран включённым и не меняй яркость.")
                    if(busy)Action("Открыть ход теста"){tab=1}
                    else Action("Запустить полный тест",!downloading){past=null;publicationPreview=false;a.launchSuite();busy=true;tab=1}
                } }
                item { Panel {Heading("Обновления");Line(update);Action("Проверить обновления",!busy&&!downloading){a.checkUpdates()};if(updateLink.isNotEmpty())Action(if(downloading)"Загрузка…" else "Скачать и установить APK",!busy&&!downloading){a.downloadUpdate()}} }
                if(report!=null)item { Panel {Heading("Последний результат");Text(fmt(report!!.num("score"),0),fontSize=38.sp);Line(report!!.optString("status"));Action("Открыть отчёт"){past=null;tab=2}} }
            }
            if(screen==1){
                item { Panel {
                    Heading(phase)
                    val accent=MiuixTheme.colorScheme.primary
                    Canvas(Modifier.fillMaxWidth().height(9.dp)){drawRect(Color.Gray.copy(alpha=.2f));drawRect(accent,size=Size(size.width*progress,size.height))}
                    Line("${a.completed} / ${a.planned} этапов · ${(progress*100).toInt()}% · ошибки: ${a.failed}")
                    if(busy)Action("Остановить"){a.stopRun()}else Action("К отчёту",report!=null){tab=2;past=null}
                } }
                item { Panel {
                    Heading("Телеметрия")
                    Drop("График",listOf("Мощность","Производительность","DVFS по кластерам","Эффективность / частота"),graph){graph=it}
                    when(graph){
                        0->{Plot(trace,"t","watts",false);Line("Вт · мгновенная телеметрия")}
                        1->{Plot(trace,"t","rate",false);Line(unit(a.activeMode))}
                        2->{policies.forEach{ group->Line(group.name);val values=trace.mapNotNull{p->val ids=p.optJSONArray("all_cpus")?:return@mapNotNull null;val hz=p.optJSONArray("all_khz")?:return@mapNotNull null;val fs=(0 until ids.length()).filter{ids.optInt(it) in group.cpus}.map{hz.optLong(it)}.filter{it>0};if(fs.isEmpty())null else JSONObject().put("t",p.num("t")).put("f",fs.average()/1000.0)};Plot(values,"t","f",false)}}
                        else->{Plot(trace,"mhz","efficiency",true);Line("Мощность всего устройства, не отдельной линии CPU.")}
                    }
                } }
                item { Panel {Heading("Live log");Line(log.lastOrNull()?:"Нет записей");Action(if(logOpen)"Свернуть журнал" else "Развернуть журнал"){logOpen=!logOpen};if(logOpen)log.takeLast(30).forEach{Line(it)} } }
            }
            if(screen==2){
                val shown=past?:report
                val data=rows(shown)
                if(shown==null)item{Panel{Heading("Нет результатов");Line("Сначала выполни комплексный тест.")}}
                else{
                    item { Panel {
                        Heading(if(past!=null)"Архивный отчёт" else "Результат")
                        Text(fmt(shown.num("score"),0),fontSize=42.sp)
                        Line("Cluster Score · "+shown.optString("protocol","legacy"))
                        Line(shown.optString("soc")+" · "+shown.optString("status"))
                        Line("Время: "+fmt(shown.num("elapsed_s")/60)+" мин · "+shown.optInt("completed")+"/"+shown.optInt("planned")+" этапов")
                        if(!shown.num("score").isFinite())Line("Итоговый балл недоступен: не все обязательные замеры завершены или это старый протокол.")
                        Action("Сохранить JSON-файл",!busy){a.saveFile(shown)}
                        val canPublish=remember(shown){runCatching{Score.publicPayload(shown)!=null}.getOrDefault(false)}
                        if(canPublish&&!busy)Action("Опубликовать результат"){publicationPreview=!publicationPreview}
                        if(publicationPreview&&canPublish){Line("Публично: модель, SoC, версия прошивки и Android, метрики, балл и опциональный GPU. Без логов, серийного номера и полного отпечатка прошивки. GitHub покажет черновик Issue; отправку подтверждаешь сам.");Action("Открыть черновик GitHub"){a.publish(shown)}}
                    } }
                    if(shown.optJSONObject("subscores")!=null)item { ScoreCards(shown.optJSONObject("subscores")!!) }
                    item { Panel {
                        Heading("Расшифровка")
                        ReportSummary(shown,data)
                    } }
                    item { Panel {Heading("Температура за сессию");Plot(points(shown,"thermal_trace"),"t","temp",false);Line("Батарея °C, не CPU");Heading("Энергия");Plot(points(shown,"thermal_trace"),"t","watts",false);Line("Источник: "+shown.optString("energy_method"));Line("Интеграл: "+fmt(shown.num("integrated_wh"),3)+" Wh; расхождение: "+fmt(shown.num("energy_disagreement_pct"))+"% (не доверительный интервал)") } }
                    if(data.isNotEmpty())item { Panel {
                        Heading("Детальные замеры")
                        Drop("Тест",data.map{name(it)+" · "+it.optString("group")},resultIndex){resultIndex=it;repeatIndex=0}
                        val r=data[resultIndex.coerceIn(0,data.lastIndex)]
                        val m=r.optInt("mode",-1)
                        Text(if(m in 6..9)fmt(r.num("latency_ns"))+" ns" else fmt(r.num("rate"))+" "+unit(m),fontSize=27.sp)
                        Line("Повторы: "+r.optInt("repeats")+" · диапазон: "+fmt(r.num("rate_min"))+"–"+fmt(r.num("rate_max"))+" "+unit(m))
                        Line("Частота: "+fmt(r.num("mhz"))+" MHz · батарея: "+fmt(r.num("temp_end"))+" °C");Line("Занятость CPU: "+fmt(r.num("cpu_occupancy_pct"))+"% · энергия: "+fmt(r.num("energy_wh"),4)+" Wh");Line("Размах фоновой мощности: "+fmt(r.num("baseline_spread_w"))+" W; размах мощности в тесте: "+fmt(r.num("power_sample_spread_w"))+" W")
                        Line("Устройство: "+fmt(r.num("device_w"))+" W · прирост: "+fmt(r.num("delta_w"))+" W")
                        Line("Доп. эффективность: "+fmt(r.num("eff"))+" "+effUnit(m))
                        val runs=points(r,"runs")
                        if(runs.isNotEmpty()){
                            Drop("Повтор",runs.mapIndexed{i,x->"${i+1} · "+fmt(x.num("rate"))+" "+unit(m)},repeatIndex){repeatIndex=it}
                            Drop("График",listOf("Производительность","Мощность","Частота","DVFS"),detailGraph){detailGraph=it}
                            val p=points(runs[repeatIndex.coerceIn(0,runs.lastIndex)],"trace")
                            when(detailGraph){0->Plot(p,"t","rate",false);1->Plot(p,"t","watts",false);2->Plot(p,"t","mhz",false);else->Plot(p,"mhz","efficiency",true)}
                            Heading("DVFS · доля наблюдений");FrequencyHistogram(p)
                        }
                    } }
                }
            }
            if(screen==3){
                item { Panel {
                    Heading("История")
                    Line("${history.size} сохранённых сессий")
                    Action("Импорт JSON",!busy){a.chooseImport()}
                    if(history.isNotEmpty()){
                        Drop("Выбрать сессию",history.map{sessionLabel(it)},histIndex){histIndex=it}
                        val h=history[histIndex.coerceIn(0,history.lastIndex)]
                        Line(h.optString("device")+" · "+h.optString("version")+" · "+h.optString("status"))
                        if(report!=null&&h!==report){Heading("Silicon Lab");Line("Прошивка: "+h.optString("firmware","Неизвестна"));if(h.optString("protocol")==report!!.optString("protocol")&&h.optString("version")==report!!.optString("version")&&h.num("score")>0){Line("Баллы текущего / архивного: "+fmt(report!!.num("score")/h.num("score")*100)+"%");val old=h.optJSONObject("metrics");val now=report!!.optJSONObject("metrics");for(i in 0..17){val x=old?.optDouble(i.toString(),Double.NaN)?:Double.NaN;val y=now?.optDouble(i.toString(),Double.NaN)?:Double.NaN;if(x>0&&y.isFinite())Line((MainActivity.MODES.getOrNull(i)?:i.toString())+" · "+fmt(if(i in 6..9)x/y*100 else y/x*100)+"%")}}else Line("Разные протоколы: баллы не сравниваются.")}
                        Action("Открыть"){past=h;resultIndex=0;repeatIndex=0;publicationPreview=false;tab=2}
                        Action("Сохранить файл",!busy){a.saveFile(h)}
                    }
                } }
            }
            if(screen==4){
                item { Panel {
                    Heading("Community leaderboard")
                    Line(rankStatus)
                    val latest=report
                    if(latest!=null&&latest.optString("protocol")=="suite-v2"&&latest.num("score").isFinite()&&rank.isNotEmpty()){val beaten=rank.count{it.num("score")<latest.num("score")};Line("Твой результат выше "+fmt(beaten*100.0/rank.size,1)+"% загруженных записей (не глобальный процентиль).")}
                    Line("Рейтинг: последние до 100 найденных публикаций, лучший результат на аккаунт и модель. Результаты не верифицированы сервером.")
                    Action("Обновить рейтинг",!busy&&rankStatus!="Loading…"){a.refreshRanking()}
                    Action("Открыть GitHub Issues",!busy){a.openWeb("https://github.com/devine-machinery/Made-by-Devine-Machinery/issues")}
                } }
                items(rank){r->Panel{Heading("#${rank.indexOf(r)+1} · "+r.optString("soc"));Text(fmt(r.num("score"),0),fontSize=30.sp);Line(r.optString("device")+" · @"+r.optString("author"));Line(r.optString("firmware"));Action("Публикация",!busy){a.openWeb(r.optString("url"))}}}
            }
        }
        }
        }
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal=12.dp,vertical=8.dp)){
            FloatingNavigationBar {
                titles.forEachIndexed { index,title -> FloatingNavigationBarItem(selected=tab==index,onClick={tab=index;if(index==2){past=null;resultIndex=0;publicationPreview=false}},icon=ImageVector.vectorResource(icons[index]),label=title) }
            }
        }
    }
}

@Composable private fun ScoreCards(scores:JSONObject){
    val tiles=listOf("cpu" to "CPU","memory" to "Memory","ai" to "AI · exp.","gpu" to "GPU · exp.","efficiency" to "Points / W","gpu_compute" to "Vulkan Compute")
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        tiles.chunked(2).forEach{ pair->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                pair.forEach{(key,label)->
                    Card(modifier=Modifier.weight(1f),insideMargin=PaddingValues(14.dp)){
                        Column(verticalArrangement=Arrangement.spacedBy(6.dp)){Line(label);Text(fmt(scores.num(key),0),fontSize=28.sp)}
                    }
                }
            }
        }
        Line("AI/GPU — экспериментальные баллы; Efficiency — баллы на средний ватт всей сессии.")
    }
}
@Composable private fun ReportSummary(j:JSONObject,data:List<JSONObject>){
    val sub=j.optJSONObject("subscores");if(sub!=null){listOf("cpu" to "CPU Score","memory" to "Memory Score","ai" to "AI Score · CPU, экспериментальный","gpu" to "GPU Score · экспериментальный","gpu_compute" to "Vulkan Compute","gpu_rt" to "Ray Query","efficiency" to "Efficiency · балл/Вт").forEach{(key,label)->Line(label+": "+fmt(sub.num(key),0))}}
    if(sub!=null&&sub.has("experimental_reference"))Line("AI/GPU: предварительные эталоны для новых нагрузок; при отсутствии обязательного теста — N/A.")
    val m=j.optJSONObject("metrics")
    if(m!=null){
        val cpu=m.optDouble("0",Double.NaN);val fp=m.optDouble("1",Double.NaN);val q=m.optDouble("10",Double.NaN)
        Line("CPU: INT64 "+fmt(cpu)+" Munit/s; FP32 "+fmt(fp)+" Munit/s. INT8 "+fmt(q/1000)+" GMAC/s ("+fmt(q/500000,3)+" TOPS при 2 операциях на MAC).")
        Line("Память: 32 KiB "+fmt(m.optDouble("2",Double.NaN))+" MB/s; 32 MiB "+fmt(m.optDouble("5",Double.NaN))+" MB/s. Это размеры рабочих массивов, а не гарантированные уровни кэша.")
        Line("Задержка: "+fmt(m.optDouble("6",Double.NaN))+" ns на 32 KiB → "+fmt(m.optDouble("9",Double.NaN))+" ns на 32 MiB. Меньше — лучше.")
        Line("Атомная физика: "+fmt(m.optDouble("11",Double.NaN))+" Msamples/s · численное интегрирование орбитали 1s.")
        Line("GPU ray query: "+fmt(m.optDouble("12",Double.NaN))+" Mpaths/s; compute: "+fmt(m.optDouble("17",Double.NaN)/1000)+" GFLOPS.")
        Line("Mixed CPU: "+fmt(m.optDouble("13",Double.NaN))+" Munit/s; INT4 packed: "+fmt(m.optDouble("14",Double.NaN)/1000)+" GMAC/s; FP16: "+fmt(m.optDouble("15",Double.NaN)/1000)+" GFMA/s; GEMM: "+fmt(m.optDouble("16",Double.NaN)/1000)+" GMAC/s.")
    }
    val intRows=data.filter{it.optInt("mode",-1)==0&&it.num("rate").isFinite()}
    val all=intRows.find{it.optString("group")=="All allowed CPUs"}
    val groups=intRows.filter{it.optString("group")!="All allowed CPUs"}
    if(groups.isNotEmpty()){
        val best=groups.maxByOrNull{it.num("rate")/(it.optJSONArray("cpus")?.length()?:1).coerceAtLeast(1)}!!
        val per=best.num("rate")/(best.optJSONArray("cpus")?.length()?:1).coerceAtLeast(1)
        Line("Лучший кластер INT64 на ядро: "+best.optString("group")+" — "+fmt(per)+" Munit/s.")
        if(all!=null&&groups.size>=2){val sum=groups.sumOf{it.num("rate")};if(sum>0)Line("Масштабирование всех ядер относительно суммы отдельно измеренных кластеров: "+fmt(all.num("rate")/sum*100)+"%. Условия DVFS и температуры могут отличаться.")}
    }
    if(all!=null){
        val med=all.num("rate");val spread=(all.num("rate_max")-all.num("rate_min"))/med*100
        if(med>0&&spread.isFinite())Line("Разброс INT64: "+fmt(spread)+"% от медианы. Это разброс повторов, а не прямое доказательство троттлинга.")
    }
    val t=data.map{it.num("temp_end")}.filter{it.isFinite()}.maxOrNull()
    if(t!=null)Line("Максимум среди итоговых медианных температур батареи: "+fmt(t)+" °C (не температура CPU).")
    Line("Энергия всей сессии: "+fmt(j.num("suite_wh"),3)+" Wh; средняя мощность: "+fmt(j.num("suite_w"))+" W. Включает ожидание и работу экрана.")
    val valid=data.count{it.num("eff").isFinite()}
    Line("Дополнительная энергоэффективность доступна для "+valid+"/"+data.size+" групп тестов. При усреднённом токе или нестабильном фоне не оценивается.")
    Line("Cluster Score — геометрическое среднее 12 нормализованных метрик × 1000. GPU и батарейные измерения не входят в балл. Suite v2: эталон — первый профиль Xiaomi 15 из Suite v1; новые тесты пока не включены в общий балл.")
    Line("Для вывода о превосходстве над другим SoC сравнивай один и тот же протокол и версию.")
}
@Composable private fun Plot(points:List<JSONObject>,xKey:String,yKey:String,scatter:Boolean) {
    val xy=points.map{it.num(xKey) to it.num(yKey)}.filter{it.first.isFinite()&&it.second.isFinite()}
    if(xy.isEmpty()){Line("Нет валидных данных");return}
    val minX=xy.minOf{it.first};val maxX=xy.maxOf{it.first}
    val minY=if(scatter)xy.minOf{it.second} else minOf(0.0,xy.minOf{it.second})
    val maxY=xy.maxOf{it.second}
    val accent=MiuixTheme.colorScheme.primary
    var expanded by remember { mutableStateOf(false) }
    Action("На весь экран"){expanded=true}
    PlotCanvas(xy,xKey,yKey,scatter,minX,maxX,minY,maxY,accent,132.dp)
    if(expanded)Dialog(onDismissRequest={expanded=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Card(modifier=Modifier.fillMaxSize(),insideMargin=PaddingValues(20.dp)){
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Heading("График · "+yKey)
                Action("Закрыть"){expanded=false}
                PlotCanvas(xy,xKey,yKey,scatter,minX,maxX,minY,maxY,accent,420.dp)
            }
        }
    }
}
@Composable private fun PlotCanvas(xy:List<Pair<Double,Double>>,xKey:String,yKey:String,scatter:Boolean,minX:Double,maxX:Double,minY:Double,maxY:Double,accent:Color,height:androidx.compose.ui.unit.Dp){
    var picked by remember(xy,xKey,yKey){mutableIntStateOf(-1)}
    Canvas(Modifier.fillMaxWidth().height(height).pointerInput(xy){detectTapGestures{p->val fraction=(p.x/size.width).coerceIn(0f,1f);val target=minX+(maxX-minX)*fraction;picked=xy.indices.minByOrNull{kotlin.math.abs(xy[it].first-target)}?:-1}}) {
        val left=8.dp.toPx();val right=size.width-left;val top=8.dp.toPx();val bottom=size.height-top
        for(i in 0..4){val y=top+(bottom-top)*i/4;drawLine(Color.Gray.copy(alpha=.2f),Offset(left,y),Offset(right,y),1.dp.toPx())}
        val coords=xy.map{(x,y)->Offset(left+((x-minX)/(maxX-minX).coerceAtLeast(.0001)).toFloat()*(right-left),bottom-((y-minY)/(maxY-minY).coerceAtLeast(.0001)).toFloat()*(bottom-top))}
        if(!scatter) coords.zipWithNext().forEach{(p,q)->drawLine(accent,p,q,2.dp.toPx())}
        coords.forEach{drawCircle(accent,if(scatter)3.dp.toPx() else 2.dp.toPx(),it)}
        if(picked in coords.indices){val p=coords[picked];drawLine(accent.copy(alpha=.6f),Offset(p.x,top),Offset(p.x,bottom));drawCircle(accent,6.dp.toPx(),p)}
    }
    Line((if(xKey=="t")"Время, с" else if(xKey=="mhz")"Частота, MHz" else xKey)+" "+fmt(minX)+" – "+fmt(maxX)+" · "+(if(yKey=="watts")"Вт" else if(yKey=="temp")"°C" else if(yKey=="mhz"||yKey=="f")"MHz" else yKey)+" "+fmt(minY)+" – "+fmt(maxY));if(picked in xy.indices)Line("Выбрано: "+fmt(xy[picked].first)+" · "+fmt(xy[picked].second))
}

@Composable private fun FrequencyHistogram(p:List<JSONObject>){
    val groups=sortedMapOf<String,MutableList<Long>>()
    for(point in p){val a=point.optJSONArray("all_cpus")?:continue;val b=point.optJSONArray("all_khz")?:continue;for(i in 0 until minOf(a.length(),b.length())){val f=b.optLong(i);if(f>0)groups.getOrPut("CPU "+a.optInt(i)){mutableListOf()}.add(f)}}
    for((label,values) in groups){val counts=values.groupingBy{it}.eachCount().entries.sortedByDescending{it.value};Line(label+" · "+counts.take(3).joinToString(" / "){fmt(it.key/1000.0,0)+" MHz: "+fmt(it.value*100.0/values.size,0)+"%"});}
    Line("Доля выборок, не аппаратный time-in-state.")
}
