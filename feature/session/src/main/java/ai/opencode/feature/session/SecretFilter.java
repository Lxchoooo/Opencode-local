package ai.opencode.feature.session;

import java.util.regex.Pattern;

/** For text leaving the app. Never send tool payloads through a text heuristic alone. */
public final class SecretFilter {
    private SecretFilter() {}
    private static final String MASK = "[oculto]";
    private static final Pattern[] RULES = {
        Pattern.compile("(?im)^[ \\t]*(?:set-cookie|cookie|authorization|proxy-authorization|x-api-key|x-auth-token)\\s*:[^\\r\\n]*"),
        Pattern.compile("(?i)[\\x22']?(?:[\\w.-]{0,64}(?:password|passwd|secret|token|credential|api[_-]?key|authorization|cookie|private[_-]?key)|--auth)[\\x22']?\\s*[:=]\\s*(?:\\x22(?:[^\\x22\\\\]++|\\\\.)*+\\x22|'[^']*'|[^\\s,;&}]+)"),
        Pattern.compile("(?i)(?:[?&](?:key|auth|sig|signature|access_token|api_key|x-amz-signature|x-goog-signature)=)[^&\\s\\x22']+"),
        Pattern.compile("(?is)-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(?:-----END [A-Z ]*PRIVATE KEY-----|\\z)"),
        Pattern.compile("(?im)^[ \\t]*(?:proxy-authorization|authorization|cookie|set-cookie|x-api-key|x-auth-token|x-access-token|private-token)\\s*:[^\\r\\n]*"),
        Pattern.compile("(?i)(?:https?|ssh)://[^/\\s@]{1,2048}@"),
        Pattern.compile("(?i)\\b(?:bearer|basic|token)\\s+[a-z0-9._~+/=-]{4,}"),
        Pattern.compile("(?i)(?:[a-z0-9_\\-]{0,32}(?:token|password|passwd|secret|authorization|api[-_]?key|cookie|sessionid|access[-_]?key|credential|signature)|--auth|--password)[\\x22']?\\s*(?:[:=]|\\s)\\s*(?:\\x22[^\\x22\\r\\n]*\\x22|'[^'\\r\\n]*'|[^&\\s,;<>]+)"),
        Pattern.compile("(?i)(?:github_pat_|gh[pousr]_|sk[-_]|glpat-|xox[baprs]-|AIza|npm_|AKIA|hf_|ya29\\.)[a-z0-9_./+=-]{6,}"),
        Pattern.compile("eyJ[a-zA-Z0-9_-]+\\.[a-zA-Z0-9_-]+\\.[a-zA-Z0-9_-]+")
    };
    private static volatile String[] registered = new String[0];
    public static synchronized void register(String[] values) {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        for (String value : values) if (value.length() >= 6 && value.length() <= 8192 && all.size()<256) all.add(value);
        for (String old : registered) if (all.size()<256) all.add(old);
        String[] valuesByLength = all.toArray(new String[0]);
        java.util.Arrays.sort(valuesByLength, (a,b) -> Integer.compare(b.length(), a.length()));
        registered = valuesByLength;
    }
    public static String clean(String text) {
        for (String literal : registered) text = text.replace(literal, MASK);
        for (Pattern pattern : RULES) text = pattern.matcher(text).replaceAll(MASK);
        return text;
    }
}
