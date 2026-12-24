package ai.opencode.app.local;
interface IChatShell {
    void destroy() = 16777114;
    String runCommand(String script) = 1;
}
