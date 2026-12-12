package ai.opencode.feature.transcript.markdown.ui

import ai.opencode.core.sharing.FileDirectory
import ai.opencode.core.sharing.SharedKey
import ai.opencode.core.sharing.shared
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.feature.transcript.R
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.security.MessageDigest

internal data class CardField(val id: String, val label: String, val options: List<String>, val initial: String, val answer: String?)
internal data class NativeCard(val type: String, val title: String, val fallback: String, val fields: List<CardField>, val group: String?)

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
            require(obj.keys.all { it in setOf("type","schemaVersion","title","fields","componentId","fallbackText","sharedGroup","actions") })
            require(obj["schemaVersion"] == JsonPrimitive(1) && identifier.matches(obj.str("componentId")))
            val type = obj.str("type")
            require(type in setOf("form","quiz","calculator","comparison","suggestions","organizer","chart"))
            val group = obj["sharedGroup"]?.let { obj.str("sharedGroup").also { require(identifier.matches(it)) } }
            obj["actions"]?.jsonArray?.forEach {
                require(it.jsonObject.keys.all { k -> k in setOf("id","type","label") })
                require(it.jsonObject.str("type") == "submitValues")
            }
            val fields = obj.getValue("fields").jsonArray.map {
                val f = it.jsonObject
                require(f.keys.all { k -> k in setOf("type","id","label","options","default","min","max","step","answer") })
                val id = f.str("id")
                require(identifier.matches(id))
                val options = when (f.str("type")) {
                    "slider" -> {
                        val min = f.str("min").toInt()
                        val max = f.str("max").toInt()
                        val step = f.str("step").toInt()
                        require(min in -100000..100000 && max in min..100000 && step in 1..100000 && (max-min)/step <= 100)
                        (min..max step step).map { n -> n.toString() }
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
                CardField(id, if (f.containsKey("label")) f.str("label") else id, options, initial, answer)
            }
            require(fields.size in 1..12 && fields.distinctBy { it.id }.size == fields.size)
            NativeCard(type, obj.str("title"), obj.str("fallbackText"), fields, group)
        }.getOrNull()
    }
}

private val cardValues = SharedKey.fileStorage<Map<String, Map<String,String>>>(FileDirectory.Documents, "native-card-values-v1.json", emptyMap())
internal fun cardKey(vararg parts: String): String {
    val data = parts.joinToString("") { "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(data.toByteArray()).joinToString("") { "%02x".format(it) }
}

@Composable
internal fun CardBlock(source: String, server: String, directory: String, session: String, message: String, block: Int, copy: (String) -> Unit) {
    val card by produceState<NativeCard?>(null, source) { value = withContext(Dispatchers.Default) { CardParser.parse(source) } }
    val model = card ?: return
    val localKey = remember(source, server, directory, session, message, block) { cardKey(server,directory,session,message,block.toString(),source) }
    val values = remember { shared(cardValues) }
    val all by values.flow.collectAsState()
    val sync = model.group != null && all[localKey]?.get("!sync") == "1"
    val target = if (sync) cardKey(server,directory,session,"shared",model.group!!) else localKey
    val current = model.fields.associate { f -> f.id to (all[target]?.get(f.id)?.takeIf { it in f.options } ?: f.initial) }
    var graded by remember(localKey,current) { mutableStateOf(false) }
    var expanded by remember(localKey) { mutableStateOf(false) }
    var full by remember(localKey) { mutableStateOf(false) }
    fun write(id: String, data: Map<String,String>) {
        values.update { old ->
            val previous = old[id].orEmpty()
            val next = previous + data
            if ((old.size >= 200 && id !in old) || next.size > 24 || next.values.sumOf { it.length } > 2048) {
                full = true
                old
            } else old + (id to next)
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(model.title, style = OpenCodeTextStyles.headline)
        Text(model.fallback, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.secondaryText)
        if (full) Text(stringResource(R.string.card_full))
        if (!expanded) {
            TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.card_open)) }
        } else {
            if (model.group != null) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(sync, { write(localKey, mapOf("!sync" to if (it) "1" else "0")) })
                Text(stringResource(R.string.card_sync, model.group))
            }
            val order = all[target]?.get("!order")?.split(",").orEmpty()
            val fields = model.fields.sortedBy { order.indexOf(it.id).takeIf { n -> n >= 0 } ?: Int.MAX_VALUE }
            for ((index,field) in fields.withIndex()) key(field.id) {
                val value = current.getValue(field.id)
                Text(field.label, style = OpenCodeTextStyles.footnote)
                if (model.type == "organizer" && index > 0) TextButton(onClick = {
                    val ids = fields.map { it.id }.toMutableList()
                    ids.add(index-1,ids.removeAt(index))
                    write(target,mapOf("!order" to ids.joinToString(",")))
                }) { Text(stringResource(R.string.card_up)) }
                if (field.options.size <= 5) {
                    for (option in field.options) TextButton(onClick = { write(target,mapOf(field.id to option)) }) {
                        Text(if (value == option) "✓  $option" else option)
                    }
                } else {
                    Text(value)
                    Slider(value = field.options.indexOf(value).toFloat(), onValueChange = {
                        write(target,mapOf(field.id to field.options[Math.round(it)]))
                    }, valueRange = 0f..field.options.lastIndex.toFloat(), steps = field.options.size - 2)
                }
                if (model.type == "chart") {
                    val max = current.values.maxOf { it.toInt() }.coerceAtLeast(1)
                    LinearProgressIndicator(progress = { value.toFloat()/max }, modifier = Modifier.fillMaxWidth())
                }
            }
            if (model.type == "calculator") Text("Σ = " + current.values.sumOf { it.toInt() })
            if (model.type == "quiz") {
                if (graded) Text("${fields.count { current[it.id] == it.answer }} / ${fields.size}")
                TextButton(onClick = { graded = true }) { Text(stringResource(R.string.card_grade)) }
            }
            Row {
                TextButton(onClick = { copy(buildJsonObject { fields.forEach { put(it.id, current.getValue(it.id)) } }.toString()) }) {
                    Text(stringResource(ai.opencode.core.R.string.common_copy))
                }
                TextButton(onClick = { write(target, model.fields.associate { it.id to it.initial } + ("!order" to "")); graded = false }) {
                    Text(stringResource(R.string.card_reset))
                }
                TextButton(onClick = { expanded = false }) { Text(stringResource(ai.opencode.core.R.string.common_close)) }
            }
        }
    }
}
