package dev.phoneagent.shellruntime

/** No external host, class name, package name or ADB command is accepted from UI or bridge. */
internal object LaunchProtocol {
    const val HOST = "127.0.0.1"
    const val APP = "dev.phoneagent.lab"
    const val AUTHORITY = "$APP.shell_runtime"
    const val DESCRIPTOR = "$APP.IAgentCall"
    const val ENTRY = "dev.phoneagent.shellruntime.ShellEntry"
    const val HANDOFF = "publish_call_service"
    const val NONCE = "nonce"
    const val SERVICE = "service"
    const val OWNER = "owner"

    fun port(value: Int) = value in 1024..65535
    fun code(value: String) = value.matches(Regex("[0-9]{6}"))
    fun nonce(value: String) = value.matches(Regex("[0-9a-f]{64}"))

    fun parsePairReply(text: String): Pair<Int, String>? {
        val fields = text.trim().split(Regex("\\s+"))
        if (fields.size != 2) return null
        val parsedPort = fields[0].toIntOrNull() ?: return null
        return if (port(parsedPort) && code(fields[1])) parsedPort to fields[1] else null
    }

    fun launchCommand(apkPath: String, token: String): String {
        require(nonce(token))
        require(apkPath.startsWith("/data/app/") && apkPath.endsWith("/base.apk"))
        val quoted = "'" + apkPath.replace("'", "'\\''") + "'"
        return "export CLASSPATH=$quoted; /system/bin/nohup /system/bin/app_process /system/bin " +
            "--nice-name=$APP:embedded_shell $ENTRY $token </dev/null >/dev/null 2>&1 &\nexit\n"
    }
}
