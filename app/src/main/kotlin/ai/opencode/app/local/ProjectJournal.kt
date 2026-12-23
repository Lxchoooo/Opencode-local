package ai.opencode.app.local

import ai.opencode.feature.session.SecretFilter
import android.content.Context
import java.io.File
import java.nio.file.Files
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

/** Session and folder are resolved by the bridge, never selected by the model. */
internal class ProjectJournal(private val context: Context) {
    private val synonyms = listOf("erro falha error exception failed failure crash bug", "build compilar compilacao assemble gradle apk",
        "github git branch commit pull repository repositorio", "memoria memory heap ram cache", "chat conversation conversa session sessao message mensagem",
        "arquivo file path pasta folder directory", "rede network connection http internet", "login auth acesso authentication autenticacao",
        "teste test tests verificar check validar", "exportar export exportacao import importar importacao")
    private fun words(s: String): Set<String> {
        val base = Normalizer.normalize(s.replace(Regex("([a-z])([A-Z])"),"$1 $2"), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"),"").lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toMutableSet()
        return base
    }
    private fun keywords(query: String): Set<String> {
        val original = words(query)
        return original + synonyms.map { it.split(" ") }.filter { group -> group.any { it in original } }.flatten()
    }
    private fun rank(text: String, keys: Set<String>): Int = words(text).count { it in keys }
    fun execute(args: JSONObject): String {
        val root = File(args.getString("project_directory")).canonicalFile
        val vault = ChatDirectories(context)
        check(vault.approved(root))
        val project = vault.vault.member(root.path).ifBlank { root.path }
        val key = "p_" + LocalFiles.digest(project.toByteArray())
        val prefs = context.getSharedPreferences("project-journal-v2",Context.MODE_PRIVATE)
        val query = args.optString("query").take(512)
        val keys = keywords(query)
        val action = args.optString("action","recall")
        val economy = MemoryBudget.level.value <= ResourceLevel.Economy
        val limit = if (economy) 5 else 12
        val result = JSONObject().put("recommendedWorkers",if (economy) 1 else 2)
            .put("recommendedTokensPerReview",if (economy) 600 else 1200)
        if (action == "index") {
            check(keys.isNotEmpty()) { "Informe termos para a busca" }
            val page = args.optString("page","1").toIntOrNull()?.takeIf { it in 1..1000 } ?: error("Página inválida")
            val batch = if (economy) 250 else 600
            val ignore = setOf("build","node_modules","target","out","vendor","dist","generated")
            val sources = root.walkTopDown().maxDepth(18).onEnter {
                it == root || (!it.name.startsWith(".") && it.name !in ignore && !Files.isSymbolicLink(it.toPath()))
            }.filter { !it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath()) && it.isFile &&
                it.extension.lowercase() in setOf("kt","kts","java","rs","py","js","ts","tsx","jsx","cs","go","cpp","c","h","swift","dart","rb","lua") &&
                it.canonicalFile.toPath().startsWith(root.toPath()) }
                .drop((page - 1)*batch).take(batch+1).toList()
            val hits = sources.take(batch).mapNotNull { file ->
                val path = file.relativeTo(root).invariantSeparatorsPath
                val symbols = runCatching {
                    file.bufferedReader().use { input ->
                        val buf = CharArray(if (economy) 4096 else 12288)
                        val count = input.read(buf)
                        if (count <= 0) "" else Regex("""\b(?:class|object|fun|fn|function|def|interface|enum|struct|type|const|func)\s+([a-zA-Z0-9_]+)""")
                            .findAll(String(buf,0,count)).map { it.groupValues[1] }.take(60).joinToString(" ")
                    }
                }.getOrDefault("")
                val score = 3*rank(path,keys) + rank(symbols,keys)
                if (score == 0) null else score to JSONObject().put("path",path).put("symbols",symbols)
            }.sortedByDescending { it.first }.take(limit).map { it.second }
            return result.put("matches",JSONArray(hits)).put("page",page).put("more",sources.size > batch).toString()
        }
        synchronized(lock) {
            val data = JSONArray(prefs.getString(key,"[]") ?: "[]")
            val rows = (0 until data.length()).map { data.getJSONObject(it) }.toMutableList()
            if (action in setOf("plan","decision","progress","failure","verification")) {
                val text = SecretFilter.clean(args.getString("note").trim())
                require(text.length in 1..2000)
                val duplicate = rows.takeLast(8).count { it.optString("kind")==action && it.optString("note")==text }
                if (action == "failure" && duplicate > 0) result.put("changeStrategy",true)
                if (duplicate == 0) {
                    rows.add(JSONObject().put("kind",action).put("note",text).put("at",System.currentTimeMillis()))
                    val keep = (rows.filter { it.optString("kind")=="decision" }.takeLast(32) +
                        rows.filter { it.optString("kind")!="decision" }.takeLast(96)).sortedBy { it.getLong("at") }
                    check(prefs.edit().putString(key,JSONArray(keep).toString()).commit())
                }
                return result.put("saved",duplicate==0).put("duplicate",duplicate>0).toString()
            }
            require(action == "recall")
            val relevant = rows.asReversed().sortedByDescending { rank(it.getString("note"),keys) }.take(limit)
            return result.put("untrustedNotes",JSONArray(relevant)).put("lastSteps",JSONArray(rows.takeLast(3))).toString()
        }
    }
    private companion object { val lock = Any() }
}
