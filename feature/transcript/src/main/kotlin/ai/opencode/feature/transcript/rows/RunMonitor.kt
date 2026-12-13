package ai.opencode.feature.transcript.rows

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.json.*

/** Receives a validated GitHub REST resource path. Credentials stay in the app module. */
val LocalRunReader = staticCompositionLocalOf<(suspend (String) -> String)?> { null }

internal data class RunSnapshot(val result: String, val finished: Boolean, val warning: String?)

internal object RunMonitor {
    private val run = Regex("https://github\\.com/([a-zA-Z0-9_-][a-zA-Z0-9_.-]*/[a-zA-Z0-9_-][a-zA-Z0-9_.-]*)/actions/runs/([0-9]{1,20})")
    fun accepts(link: String) = run.matches(link)

    suspend fun refresh(link: String, read: suspend (String) -> String): RunSnapshot {
        val (repo,id) = requireNotNull(run.matchEntire(link)).destructured
        val resource = "/repos/$repo/actions/runs/$id"
        val data = Json.parseToJsonElement(read(resource)).jsonObject
        require(data["id"]?.jsonPrimitive?.content == id &&
            data["repository"]?.jsonObject?.get("full_name")?.jsonPrimitive?.content.equals(repo,true)) {
            "Execução divergente da solicitada"
        }
        val finished = data["status"]?.jsonPrimitive?.content == "completed"
        var warning: String? = null
        val jobs = try {
            val response = Json.parseToJsonElement(read("$resource/jobs?per_page=10")).jsonObject
            if ((response["total_count"]?.jsonPrimitive?.intOrNull ?: 0) > 10) warning = "Primeiros 10 jobs disponíveis aqui. Abra o GitHub para ver todos."
            response.getValue("jobs").jsonArray.filter { it.jsonObject["run_id"]?.jsonPrimitive?.content == id }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) {
            warning = "Não foi possível consultar os jobs."
            emptyList()
        }
        val compact = buildJsonObject {
            put("run_id",id)
            for (k in listOf("name","status","conclusion","run_started_at","updated_at")) data[k]?.let { put(k,it) }
            put("jobs",JsonArray(jobs))
        }
        return RunSnapshot(compact.toString(),finished,warning)
    }
}
