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
    private fun message(item: JsonObject): JsonObject? {
        val kind=item.plain("type") ?: return null
        if (kind !in setOf("assistant","user","shell")) return null
        return buildJsonObject {
            put("type",kind)
            identity(item)
            when (kind) {
                "user" -> put("text",clean(item.plain("text")))
                "shell" -> {
                    put("command","[oculto]")
                    put("output",buildJsonObject { put("output","[oculto]") })
                }
                "assistant" -> put("content",buildJsonArray {
                    var omitted=false
                    for (value in (item["content"] as? JsonArray).orEmpty()) {
                        val part=value as? JsonObject
                        val visible=part?.takeIf { it.plain("type")=="text" }?.plain("text")
                        if (visible==null && omitted) continue
                        omitted=visible==null
                        add(buildJsonObject {
                            put("type","text")
                            put("text",if(visible==null) "[conteúdo privado omitido]" else clean(visible))
                        })
                    }
                })
            }
        }
    }
    fun sanitize(root: JsonObject): JsonObject {
        val info = root["info"] as? JsonObject ?: throw SessionExport.Failure()
        val messages = root["messages"] as? JsonArray ?: throw SessionExport.Failure()
        return buildJsonObject {
            put("info",buildJsonObject {
                identity(info)
                put("title",clean(info.plain("title")))
            })
            put("messages",buildJsonArray {
                for (value in messages) {
                    val item=value as? JsonObject ?: throw SessionExport.Failure()
                    message(item)?.let { add(it) }
                }
            })
        }
    }
    fun encoded(bytes: ByteArray): ByteArray {
        val source=Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence=true)).jsonObject
        val data=sanitize(source["data"] as? JsonObject ?: throw SessionExport.Failure())
        return buildJsonObject { put("data",data) }.toString().encodeToByteArray()
    }
}
