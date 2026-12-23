package ai.opencode.feature.session

import kotlinx.serialization.json.*

/** A public transcript is built from visible text. Never copy opaque plugin data, even for a future part type. */
object ExportPrivacy {
    private fun JsonObject.plain(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun clean(text: String?) = SecretFilter.clean(text.orEmpty())
    private fun JsonObjectBuilder.identity(item: JsonObject) {
        item.plain("id")?.takeIf { it.matches(Regex("(?:ses|msg)_[a-zA-Z0-9_-]{1,128}")) }?.let { put("id",clean(it)) }
        val time = item["time"] as? JsonObject ?: return
        put("time",buildJsonObject {
            for (key in listOf("created","updated","completed")) {
                val value = time[key] as? JsonPrimitive ?: continue
                if (!value.isString && value.longOrNull != null) put(key,value)
            }
        })
    }
    private fun tool(part: JsonObject, detailed: Boolean): String {
        val state = part["state"] as? JsonObject
        val name = (part.plain("name") ?: part.plain("tool"))
            ?.takeIf { it.matches(Regex("[a-zA-Z0-9_.-]{1,120}")) } ?: "tool"
        val status = when (state?.plain("status")) {
            "completed", "success" -> "concluída"
            "failed", "error" -> "falhou"
            "running" -> "em execução"
            "pending" -> "pendente"
            "cancelled", "canceled" -> "cancelada"
            else -> "estado indisponível"
        }
        val summary = "Ferramenta `" + clean(name) + "` · " + status
        if (!detailed || state == null) return summary
        val lines = (state["content"] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonObject)?.takeIf { p -> p.plain("type") == "text" }?.plain("text")
        }
        val output = lines.joinToString("\n").ifBlank { state.plain("output").orEmpty() }
        val error = (state["error"] as? JsonObject)?.plain("message") ?: state.plain("error")
        val input = state["input"] as? JsonObject ?: part["input"] as? JsonObject
        val args = listOf("command","path","filePath","file_path","filename","owner","repo","branch",
            "sha","base","head","run_id","job_id","pull_number","action","description","subagent_type")
            .mapNotNull { key ->
                val value = input?.get(key) as? JsonPrimitive ?: return@mapNotNull null
                "$key = " + value.content
            }
        val body = clean((args + listOfNotNull(output, error)).joinToString("\n"))
        return if (body.isBlank()) summary else summary + "\n\n" + body.prependIndent("    ")
    }

    private fun message(item: JsonObject, detailed: Boolean): JsonObject? {
        val info = item["info"] as? JsonObject
        val kind = item.plain("type") ?: item.plain("role") ?: info?.plain("role") ?: return null
        val parts = item["content"] as? JsonArray ?: item["parts"] as? JsonArray
        val direct = item.plain("text") ?: item.plain("content")
        val visibleParts = parts.orEmpty().filterIsInstance<JsonObject>().filter {
            it["synthetic"] != JsonPrimitive(true) && it["ignored"] != JsonPrimitive(true)
        }
        if (kind !in setOf("assistant","user","shell")) return null
        return buildJsonObject {
            put("type",kind)
            identity(info ?: item)
            when (kind) {
                "user" -> put("text",clean(direct?.takeIf { it.isNotBlank() } ?: visibleParts.filter { it.plain("type") == "text" }.mapNotNull { it.plain("text") }.joinToString("\n")))
                "shell" -> {
                    put("command", if (detailed) clean(item.plain("command")) else "[oculto]")
                    val result = item["output"] as? JsonObject
                    val output = listOfNotNull(result?.plain("output") ?: item.plain("output"), result?.plain("stderr"), item.plain("stderr"),
                        (item["exit"] as? JsonPrimitive)?.content?.let { "exit = $it" }).joinToString("\n")
                    put("output",buildJsonObject { put("output",if (detailed) clean(output) else "[oculto]") })
                }
                "assistant" -> put("content",buildJsonArray {
                    var hasText = false
                    fun addText(value: String) {
                        add(buildJsonObject { put("type","text"); put("text",value) })
                    }
                    for (part in visibleParts) {
                        when (part.plain("type")) {
                            "text" -> part.plain("text")?.takeIf { it.isNotBlank() }?.let {
                                hasText = true
                                addText(clean(it))
                            }
                            "tool" -> addText(tool(part, detailed))
                            "patch", "file", "subtask", "retry" -> {
                                val fields = listOf("filename", "path", "description", "agent", "status", "action")
                                    .mapNotNull { part.plain(it) } + (part["files"] as? JsonArray).orEmpty()
                                    .mapNotNull { (it as? JsonPrimitive)?.content }
                                if (fields.isNotEmpty()) addText(clean(part.plain("type") + " · " + fields.joinToString("\n")))
                            }
                        }
                    }
                    if (!hasText && !direct.isNullOrBlank()) addText(clean(direct))
                    ((info ?: item)["error"] as? JsonObject)?.let { err ->
                        (err.plain("message") ?: (err["data"] as? JsonObject)?.plain("message"))?.let { addText(clean("Erro · " + it)) }
                    }
                })
            }
        }
    }
    fun sanitize(root: JsonObject, detailed: Boolean = true): JsonObject {
        val info = root["info"] as? JsonObject ?: throw SessionExport.Failure()
        val messages = root["messages"] as? JsonArray ?: throw SessionExport.Failure()
        return buildJsonObject {
            put("transcriptVersion", 2)
            put("info",buildJsonObject {
                identity(info)
                put("title",clean(info.plain("title")))
            })
            put("messages",buildJsonArray {
                for (value in messages) {
                    val item=value as? JsonObject ?: throw SessionExport.Failure()
                    val entry = message(item, detailed) ?: continue
                    if (entry.plain("type") == "assistant" && (entry["content"] as? JsonArray).isNullOrEmpty()) continue
                    add(entry)
                }
            })
        }
    }
    fun encoded(bytes: ByteArray, detailed: Boolean = true): ByteArray {
        val source=Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence=true)).jsonObject
        val data=sanitize(source["data"] as? JsonObject ?: source, detailed)
        return buildJsonObject { put("data",data) }.toString().encodeToByteArray()
    }
}
