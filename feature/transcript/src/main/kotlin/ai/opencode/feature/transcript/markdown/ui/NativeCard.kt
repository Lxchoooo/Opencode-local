package ai.opencode.feature.transcript.markdown.ui

import ai.opencode.core.sharing.FileDirectory
import ai.opencode.core.sharing.SharedKey
import ai.opencode.core.sharing.shared
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.feature.transcript.R
import androidx.compose.foundation.layout.*
import ai.opencode.core.dependencies.dependency
import ai.opencode.core.haptics.HapticsClient
import ai.opencode.core.haptics.Haptic
import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectTapGestures
import ai.opencode.core.motion.rememberReduceMotion
import ai.opencode.core.motion.Motion
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.geometry.Offset
import ai.opencode.core.ui.OpenCodeTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.security.MessageDigest

internal data class CardField(val id: String, val label: String, val options: List<String>, val initial: String, val answer: String?, val text: Boolean, val detail: String?, val minLength: Int = 0, val maxLength: Int = 160, val next: List<String> = emptyList()) {
    fun valid(value: String) = if (text) value.length <= maxLength && value.trim().length >= minLength else value in options
}
internal data class NativeCard(val type: String, val title: String, val fallback: String, val fields: List<CardField>, val group: String?, val operation: String, val unit: String, val captions: List<String>)

internal fun relativeChange(base: String, value: String): Double? {
    val start = base.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return null
    val end = value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
    return ((end - start) / start).takeIf { it.isFinite() }
}

internal fun distribution(values: List<Int>): List<Double?> {
    val sum = values.sumOf { it.toLong() }
    return values.map { if (sum > 0) it.toDouble() / sum else null }
}

private val types = listOf("form","quiz","calculator","comparison","suggestions","organizer","chart","diagram","preview","notification")
private val disabled = SharedKey.fileStorage<Set<String>>(FileDirectory.Documents,"disabled-cards-v1.json",emptySet())
private val pinned = SharedKey.fileStorage<Map<String,List<String>>>(FileDirectory.Documents,"card-pins-v1.json",emptyMap())
internal object CardParser {
    private val identifier = Regex("[A-Za-z0-9_-]{1,64}")
    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content.also { require(it.length in 1..256) }
    fun parse(source: String): NativeCard? {
        if (source.length > 65536 || source.toByteArray().size > 65536) return null
        var quoted = false
        var escape = false
        var depth = 0
        var nodes = 1
        for (c in source) {
            if (escape) { escape = false; continue }
            if (quoted && c == '\\') { escape = true; continue }
            if (c == '"') quoted = !quoted
            if (quoted) continue
            if (c == '[' || c == '{') { if (++depth > 8) return null }
            if (c == ']' || c == '}') { if (--depth < 0) return null }
            if ((c == ':' || c == ',') && ++nodes > 150) return null
        }
        if (depth != 0 || quoted) return null
        return runCatching {
            val obj = Json.parseToJsonElement(source).jsonObject
            require(obj.keys.all { it in setOf("type","schemaVersion","title","fields","componentId","fallbackText","sharedGroup","actions","unit","operation","captions") })
            require(obj["schemaVersion"] == JsonPrimitive(1) && identifier.matches(obj.str("componentId")))
            val type = obj.str("type")
            require(type in types)
            val operation = obj["operation"]?.let { obj.str("operation") } ?: "sum"
            require(operation in listOf("sum","product","ratio","transferSeconds"))
            require(operation == "sum" || type == "calculator")
            val unit = obj["unit"]?.let { obj.str("unit") } ?: ""
            val group = obj["sharedGroup"]?.let { obj.str("sharedGroup").also { require(identifier.matches(it)) } }
            obj["actions"]?.jsonArray?.forEach {
                require(it.jsonObject.keys.all { k -> k in setOf("id","type","label") })
                require(it.jsonObject.str("type") == "submitValues")
            }
            val fields = obj.getValue("fields").jsonArray.map {
                val f = it.jsonObject
                require(f.keys.all { k -> k in setOf("type","id","label","options","default","min","max","step","answer","detail","minLength","maxLength","next") })
                val id = f.str("id")
                require(identifier.matches(id))
                val limited = "minLength" in f || "maxLength" in f
                require(!limited || (type == "form" && f.str("type") == "text"))
                val low = f["minLength"]?.let { f.str("minLength").toInt() } ?: 0
                val high = f["maxLength"]?.let { f.str("maxLength").toInt() } ?: 160
                require(high in 1..160 && low in 0..high)
                val options = when (f.str("type")) {
                    "slider" -> {
                        val min = f.str("min").toInt()
                        val max = f.str("max").toInt()
                        val step = f.str("step").toInt()
                        require(min in -100000..100000 && max in min..100000 && step in 1..100000 && (max-min)/step <= 100)
                        (min..max step step).map { n -> n.toString() }
                    }
                    "text" -> {
                        require(type in listOf("form","notification","preview"))
                        listOf(f["default"]?.jsonPrimitive?.content.orEmpty().also { v -> require(v.length <= high) })
                    }
                    "select" -> f.getValue("options").jsonArray.map { option -> option.jsonPrimitive.content.also { v -> require(v.length in 1..160) } }
                    "toggle" -> listOf("false","true")
                    else -> error("type")
                }
                require(options.size in 1..101 && options.distinct().size == options.size)
                val initial = f["default"]?.jsonPrimitive?.content ?: options.first()
                require(initial in options)
                if (type in setOf("calculator","chart")) require(options.all { v -> v.toIntOrNull() in 0..100000 })
                val answer = if (type == "quiz") f.str("answer").also { a -> require(a in options) } else null
                val links = f["next"]?.let { array ->
                    require(type=="diagram")
                    array.jsonArray.map { it.jsonPrimitive.content }.also { require(it.size==it.distinct().size) }
                }.orEmpty()
                CardField(id, if (f.containsKey("label")) f.str("label") else id, options, initial, answer, f.str("type")=="text", f["detail"]?.let { f.str("detail") }, low, high, links)
            }
            require(fields.size in 1..12 && fields.distinctBy { it.id }.size == fields.size)
            if (operation in listOf("ratio","transferSeconds")) require(fields.size==2)
            if (type=="suggestions") require(fields.size<=3)
            fields.forEachIndexed { i, node ->
                require(node.next.all { to -> fields.indexOfFirst { it.id == to } > i })
            }
            val captions = obj["captions"]?.let { array ->
                require(type=="notification" || type=="preview")
                array.jsonArray.map { caption ->
                    require(caption.jsonPrimitive.isString)
                    caption.jsonPrimitive.content.also { require(it.isNotBlank() && it.length <= 32) }
                }.also { require(it.size<=3) }
            }.orEmpty()
            NativeCard(type, obj.str("title"), obj.str("fallbackText"), fields, group, operation, unit, captions)
        }.getOrNull()
    }
}

private val cardValues = SharedKey.fileStorage<Map<String, Map<String,String>>>(FileDirectory.Documents, "native-card-values-v1.json", emptyMap())
internal fun cardKey(vararg parts: String): String {
    val data = parts.joinToString("") { "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(data.toByteArray()).joinToString("") { "%02x".format(it) }
}

@Composable
internal fun CardBlock(source: String, server: String, directory: String, session: String, message: String, block: Int, insert: ((String) -> Unit)? = null, copy: (String) -> Unit) {
    val hidden by remember { shared(disabled) }.flow.collectAsState()
    if ("*" in hidden) return
    val card by produceState<NativeCard?>(null, source) { value = withContext(Dispatchers.Default) { CardParser.parse(source) } }
    val model = card ?: return
    if (model.type in hidden) return
    val pins = remember { shared(pinned) }
    val library by pins.flow.collectAsState()
    val localKey = remember(source, server, directory, session, message, block) { cardKey(server,directory,session,message,block.toString(),source) }
    val values = remember { shared(cardValues) }
    val all by values.flow.collectAsState()
    val sync = model.group != null && all[localKey]?.get("!sync") == "1"
    val target = if (sync) cardKey(server,directory,session,"shared",model.group!!) else localKey
    val sessionKey=remember(server,directory,session) { cardKey(server,directory,session) }
    val current = model.fields.associate { f -> f.id to (all[target]?.get(f.id)?.takeIf { if (f.text) it.length<=f.maxLength else it in f.options } ?: f.initial) }
    var graded by remember(localKey,current) { mutableStateOf(false) }
    var expanded by remember(localKey) { mutableStateOf(insert != null) }
    var picked by remember(localKey) { mutableIntStateOf(0) }
    var alternate by remember(localKey) { mutableStateOf(false) }
    var full by remember(localKey) { mutableStateOf(false) }
    fun write(id: String, data: Map<String,String>) {
        values.update { old ->
            val previous = old[id].orEmpty()
            val next = previous + data + ("!scope" to sessionKey)
            if ((old.size >= 200 && id !in old) || next.size > 24 || next.filterKeys { !it.startsWith("!") }.values.sumOf { it.length } > 2048) {
                full = true
                old
            } else old + (id to next)
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(model.title, style = OpenCodeTextStyles.headline)
        Text(model.fallback, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText)
        TextButton(enabled=localKey in library || library.size<24,onClick={
            dependency(HapticsClient).play(Haptic.tap)
            pins.update { old ->
                if (localKey in old) old-localKey else if (old.size>=24) old else
                    old+(localKey to listOf(cardKey(server,directory,session),message,block.toString(),source))
            }
        }) { Text(stringResource(if (localKey in library) R.string.card_unpin else R.string.card_pin)) }
        if (full) Text(stringResource(R.string.card_full))
        if (!expanded) {
            TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.card_open)) }
        } else {
            if (model.group != null) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(sync, { write(localKey, mapOf("!sync" to if (it) "1" else "0")) })
                Text(stringResource(R.string.card_sync, model.group))
            }
            val order = (if (model.type=="organizer") all[target]?.get("!order") else null)?.split(",").orEmpty()
            val fields = model.fields.sortedBy { order.indexOf(it.id).takeIf { n -> n >= 0 } ?: Int.MAX_VALUE }
            val branching = model.fields.any { it.next.isNotEmpty() }
            val priorities = all[target]?.get("!priority").orEmpty()
            val haptic = dependency(HapticsClient)
            fun moveItem(from: Int, to: Int) {
                if (from == to || to !in fields.indices) return
                val ids = fields.map { it.id }.toMutableList()
                ids.add(to,ids.removeAt(from))
                write(target,mapOf("!order" to ids.joinToString(",")))
            }
            if (model.type == "organizer") {
                TextButton(onClick = {
                    val sorted = fields.sortedByDescending { priorities.getOrNull(model.fields.indexOf(it)) ?: '0' }
                    write(target,mapOf("!order" to sorted.joinToString(",") { it.id }))
                }) { Text(stringResource(R.string.card_group)+" · "+stringResource(R.string.card_priority)) }
            }
            if (model.type == "chart" || model.type == "comparison") {
                val chart = model.type == "chart"
                val values = fields.map { current.getValue(it.id) }
                val shares = if (chart) distribution(values.map(String::toInt)) else emptyList()
                val percent = remember(java.util.Locale.getDefault()) {
                    java.text.NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }
                }
                fields.forEachIndexed { i, field ->
                    val value = values[i]
                    val changed = !chart && value != values.first()
                    val ratio = when {
                        chart -> shares[i]
                        i == 0 || model.unit.isBlank() -> null
                        else -> relativeChange(values.first(), value)
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(field.label, Modifier.weight(1f))
                        Text(listOf(value, model.unit).filter { it.isNotBlank() }.joinToString(" "),
                            Modifier.weight(1f), fontWeight = if (changed) androidx.compose.ui.text.font.FontWeight.Bold else null)
                        Text(when {
                            ratio != null -> (if (chart) "" else "Δ ") + percent.format(ratio)
                            chart || i == 0 -> "—"
                            changed -> "≠"
                            else -> "="
                        }, Modifier.weight(1f))
                    }
                }
            }
            if (model.type == "chart") {
                val ink = OpenCodeTheme.colors.text
                val series = fields.map { current.getValue(it.id).toFloat() }
                val peak = series.max().coerceAtLeast(1f)
                val reduced=rememberReduceMotion()
                val reveal=remember(localKey) { androidx.compose.animation.core.Animatable(if(reduced) 1f else 0f) }
                LaunchedEffect(localKey,reduced) {
                    if(reduced) reveal.snapTo(1f) else reveal.animateTo(1f,Motion.microPop.spec())
                }
                Canvas(Modifier.fillMaxWidth().height(96.dp).padding(8.dp)
                    .graphicsLayer { alpha=reveal.value.coerceIn(0f,1f) }
                    .pointerInput(localKey,series.size) {
                        detectTapGestures { point ->
                            picked=Math.round(point.x/size.width.coerceAtLeast(1)*series.lastIndex).coerceIn(series.indices)
                            haptic.play(Haptic.selection)
                        }
                    }) {
                    fun point(i:Int) = Offset(i*size.width / series.lastIndex.coerceAtLeast(1), size.height*(1-series[i]/peak))
                    series.indices.forEach { i ->
                        if (i>0) drawLine(ink,point(i-1),point(i),2.dp.toPx())
                        drawCircle(ink,if(i==picked) 6.dp.toPx() else 3.dp.toPx(),point(i))
                    }
                }
                Text(fields[picked].label+" · "+current[fields[picked].id]+" "+model.unit)
            }
            if (model.type in listOf("preview","notification")) {
                val swatches = listOf(0xFF165AB6,0xFF6036AF,0xFF136844)
                val tint = all[target]?.get("!color")?.toIntOrNull()?.takeIf { it in swatches.indices } ?: 0
                val enabled = all[target]?.get("!active")!="0"
                val pair = if (alternate) MaterialTheme.colorScheme.inverseSurface to MaterialTheme.colorScheme.inverseOnSurface
                    else OpenCodeTheme.colors.canvas to OpenCodeTheme.colors.text
                Surface(color=pair.first,contentColor=pair.second,shape=MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(if(model.type=="notification") "◉  "+model.title else model.title,style=OpenCodeTextStyles.headline)
                        for (f in fields.take(if(model.type=="notification" && !alternate) 1 else fields.size))
                            Text(f.label+"   "+current[f.id])
                        if (model.type=="preview") {
                            Surface(color=if(enabled) androidx.compose.ui.graphics.Color(swatches[tint]) else androidx.compose.ui.graphics.Color.DarkGray,
                                contentColor=androidx.compose.ui.graphics.Color.White,shape=MaterialTheme.shapes.medium) {
                                Text(model.captions.firstOrNull() ?: current.getValue(fields.first().id),Modifier.padding(12.dp))
                            }
                        }
                        if (alternate && model.type=="notification") model.captions.forEach {
                            Text(it, style=OpenCodeTextStyles.headline,modifier=Modifier.padding(top=8.dp))
                        }
                    }
                }
                if (model.type=="preview") {
                    Row {
                        listOf(R.string.card_blue,R.string.card_purple,R.string.card_green).forEachIndexed { i,label ->
                            TextButton(onClick={write(target,mapOf("!color" to i.toString()))}) { Text(stringResource(label)) }
                        }
                    }
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(enabled,{write(target,mapOf("!active" to if(it) "1" else "0"))})
                        Text(stringResource(R.string.card_enabled))
                    }
                }
                TextButton(onClick={alternate=!alternate}) { Text(stringResource(if(model.type=="preview") R.string.card_theme else R.string.card_expand)) }
            }
            for ((index,field) in fields.withIndex()) key(field.id) {
                val value = current.getValue(field.id)
                if (model.type == "diagram" || model.type=="chart") {
                    if (model.type=="diagram" && !branching && index>0) Text("↓")
                    TextButton(onClick={ picked=index }) { Text(field.label + " · " + value + " " + model.unit) }
                    for (to in field.next) {
                        val dest = fields.indexOfFirst { it.id==to }
                        TextButton(onClick={picked=dest}) { Text("↳ "+fields[dest].label) }
                    }
                    if (picked==index) field.detail?.let { Text(it,style=OpenCodeTextStyles.footnote) }
                } else Text(field.label, style = OpenCodeTextStyles.footnote)
                if (model.type == "organizer") {
                    var distance by remember { mutableFloatStateOf(0f) }
                    val at = model.fields.indexOf(field)
                    val level = priorities.getOrNull(at)?.digitToIntOrNull() ?: 0
                    Text(stringResource(R.string.card_move),style=OpenCodeTextStyles.footnote,
                        modifier=Modifier.fillMaxWidth().graphicsLayer { translationY=distance }
                            .pointerInput(fields,index) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart={ haptic.play(Haptic.selection) },
                                    onDragCancel={ distance=0f },
                                    onDragEnd={
                                        val steps = Math.round(distance / 96.dp.toPx())
                                        distance=0f
                                        moveItem(index,(index+steps).coerceIn(fields.indices))
                                    },
                                    onDrag={ change, delta -> change.consume(); distance+=delta.y }
                                )
                            }.padding(vertical=12.dp))
                    val upLabel=stringResource(R.string.card_up)
                    val downLabel=stringResource(R.string.card_down)
                    Row {
                        TextButton(enabled=index>0,onClick={moveItem(index,index-1)}) { Text("↑",Modifier.semantics { contentDescription=upLabel }) }
                        TextButton(enabled=index<fields.lastIndex,onClick={moveItem(index,index+1)}) { Text("↓",Modifier.semantics { contentDescription=downLabel }) }
                        TextButton(onClick={
                            val updated = priorities.padEnd(model.fields.size,'0').toCharArray()
                            updated[at] = ((level+1)%4).digitToChar()
                            write(target,mapOf("!priority" to updated.concatToString()))
                        }) { Text(stringResource(R.string.card_priority)+" · "+level) }
                    }
                }
                if (field.text) {
                    OpenCodeTextField(value,{ write(target,mapOf(field.id to it.take(field.maxLength))) },label=field.label,modifier=Modifier.fillMaxWidth())
                    if (!field.valid(value)) Text(stringResource(R.string.card_length,field.minLength,field.maxLength),
                        style=OpenCodeTextStyles.footnote, color=MaterialTheme.colorScheme.error)
                } else if (field.options.size == 1 && model.type in listOf("diagram","chart","comparison")) {
                    // Already displayed on the node.
                } else if (field.options.size <= 5) {
                    for (option in field.options) TextButton(onClick = { write(target,mapOf(field.id to option)) }) {
                        Text(if (value == option) "✓  $option" else option)
                    }
                } else {
                    Text(value)
                    Slider(value = field.options.indexOf(value).toFloat(), onValueChange = {
                        write(target,mapOf(field.id to field.options[Math.round(it)]))
                    }, valueRange = 0f..field.options.lastIndex.toFloat(), steps = field.options.size - 2)
                }
                if (model.type=="suggestions" && insert!=null)
                    TextButton(onClick={insert(value)}) { Text(stringResource(R.string.card_insert)) }
                if (model.type == "chart") {
                    val max = current.values.maxOf { it.toInt() }.coerceAtLeast(1)
                    LinearProgressIndicator(progress = { value.toFloat()/max }, modifier = Modifier.fillMaxWidth())
                }
            }
            if (model.type == "calculator") {
                val result = calculate(model.operation, model.fields.map { current.getValue(it.id).toDouble() })
                Text("= " + (result?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() } ?: "—") + " " + model.unit)
            }
            if (model.type == "quiz") {
                if (graded) fields.forEach { field ->
                    Text((if (field.answer==current[field.id]) "✓ " else "× ") + field.label + " · " + field.answer + " " + field.detail.orEmpty())
                }
                if (graded) Text("${fields.count { current[it.id] == it.answer }} / ${fields.size}")
                TextButton(onClick = { graded = true;haptic.play(Haptic.tap) }) { Text(stringResource(R.string.card_grade)) }
            }
            if (insert!=null) TextButton(enabled=fields.all { it.valid(current.getValue(it.id)) }, onClick={insert(buildJsonObject { fields.forEach { put(it.id,current.getValue(it.id)) } }.toString())}) {
                Text(stringResource(R.string.card_insert))
            }
            Row {
                TextButton(onClick = { copy(buildJsonObject { fields.forEach { put(it.id, current.getValue(it.id)) } }.toString()) }) {
                    Text(stringResource(ai.opencode.core.R.string.common_copy))
                }
                TextButton(onClick = { write(target, model.fields.associate { it.id to it.initial } + mapOf("!order" to "", "!priority" to "", "!color" to "", "!active" to "")); graded = false }) {
                    Text(stringResource(R.string.card_reset))
                }
                TextButton(onClick = { expanded = false }) { Text(stringResource(ai.opencode.core.R.string.common_close)) }
            }
        }
    }
}

internal fun calculate(operation: String, values: List<Double>): Double? {
    if (values.isEmpty() || values.any { !it.isFinite() }) return null
    return when(operation) {
        "sum" -> values.sum()
        "product" -> values.reduce(Double::times)
        "ratio","transferSeconds" -> if (values.size!=2 || values[1]==0.0) return null
            else values[0]*(if(operation=="transferSeconds") 8.0 else 1.0)/values[1]
        else -> return null
    }.takeIf { it.isFinite() }
}

@Composable
fun CardLibrary(server:String,directory:String,session:String,insert:(String)->Unit,copy:(String)->Unit) {
    val scope = remember(server,directory,session) { cardKey(server,directory,session) }
    val flags = remember { shared(disabled) }
    val hidden by flags.flow.collectAsState()
    val library by remember { shared(pinned) }.flow.collectAsState()
    var source by remember(scope) { mutableStateOf("") }
    var showTypes by remember { mutableStateOf(false) }
    LazyColumn {
        item {
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Switch("*" !in hidden,{ on -> flags.update { if(on) it-"*" else it+"*" } })
                TextButton(onClick={ showTypes=!showTypes }) { Text(stringResource(R.string.card_all)+" ▾") }
            }
        }
        if ("*" !in hidden) {
            if (showTypes) items(types) { name ->
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(name !in hidden,{ on -> flags.update { if(on) it-name else it+name } })
                    Text(name)
                }
            }
            item {
                OpenCodeTextField(source,{ source=it.take(65537) },label=stringResource(R.string.card_json),
                    modifier=Modifier.fillMaxWidth().heightIn(max=160.dp))
                if(source.isNotBlank()) {
                    TextButton(onClick={source=""}) { Text(stringResource(R.string.card_discard)) }
                    val parsed by produceState<NativeCard?>(null,source) {
                        value=null
                        kotlinx.coroutines.delay(250)
                        value=withContext(Dispatchers.Default){CardParser.parse(source)}
                    }
                    if (parsed==null) Text(stringResource(R.string.card_invalid))
                    else if(parsed!!.type in hidden) Text("⊘ "+parsed!!.type)
                    else key(source) { CardBlock(source,server,directory,session,"@import",0,insert,copy) }
                }
            }
            items(library.filterValues { it.size==4 && it.first()==scope }.keys.toList(),key={it}) { id ->
                val row=library[id] ?: return@items
                if (source!=row[3] || row[1]!="@import")
                    CardBlock(row[3],server,directory,session,row[1],row[2].toIntOrNull() ?: return@items,insert,copy)
            }
        }
    }
}

fun removeDeletedCards(server:String,directory:String,session:String) {
    val scope=cardKey(server,directory,session)
    val pins=shared(pinned)
    val keys=pins.value.filterValues { it.firstOrNull()==scope }.keys
    pins.update { it-keys }
    shared(cardValues).update { all -> all.filterNot { (key, row) -> key in keys || row["!scope"]==scope } }
}
