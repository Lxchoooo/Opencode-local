package ai.opencode.app.local

import java.io.File

class WorkspaceRoot(root: File) {
    private val root = root.apply { mkdirs() }.canonicalFile
    fun project(id: String): File {
        require(id.matches(Regex("[a-zA-Z0-9_-]{1,64}")))
        return resolve(id).apply { mkdirs() }
    }
    fun resolve(relative: String): File {
        require(!File(relative).isAbsolute)
        val target = File(root, relative).canonicalFile
        require(target.toPath().startsWith(root.toPath()) && target != root) { "Path escapes workspace" }
        return target
    }
}
