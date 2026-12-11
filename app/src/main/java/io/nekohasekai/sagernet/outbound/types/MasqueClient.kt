package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.vtr

/** Authenticated RFC 9484 endpoint backed by sing-box's masque-client. */
class MasqueClient : Outbound("masque-client") {
    @JvmField var username = ""
    @JvmField var password = ""
    @JvmField var path = ""
    @JvmField var version = 0
    @JvmField var disable_version_fallback = false
    @JvmField var tls = Tls().apply { enabled = true }

    init {
        serverPort = 443
    }

    override fun hasTls() = true
    override fun mustTls() = true
    override fun getTls() = tls
    override fun isEndpoint() = true
    override fun displayType() = "MASQUE"
    override fun exportToLink() = exportJsonLink()

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.string("type") != type) return false
        super.parseFromJson(obj)
        username = obj.string("username")
        password = obj.string("password")
        path = obj.string("path")
        version = obj.int("version")
        disable_version_fallback = obj.bool("disable_version_fallback")
        val tlsObject = obj.obj("tls")
        tls.parseFromJson(tlsObject)
        if (!tlsObject.contains("enabled")) tls.enabled = true
        return true
    }

    private fun authError(): String =
        if (username.isBlank() || ':' in username || password.isBlank()) {
            vtr(R.string.validation_masque_client_auth)
        } else ""

    private fun tlsError(): String =
        if (!tls.enabled || tls.insecure || tls.reality.enabled) {
            vtr(R.string.validation_masque_client_tls)
        } else ""

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx.copy(skipCert = false))
        issues.addIssue(Severity.Error, "username", authError())
        issues.addIssue(Severity.Error, "tls", tlsError())
        issues.addIssue(
            Severity.Error, "version",
            Validation.oneOf(version.toString(), listOf("0", "2", "3")), version.toString(),
        )
    }

    override fun exportIdentity(): JsonObject = super.exportIdentity().apply {
        this["username"] = username
        if (path.isNotEmpty()) this["path"] = path
    }

    override fun exportToJson(): JsonObject = baseExportToJson().apply {
        writeClientOptions(this)
        this["tls"] = tls.exportToJson()
    }

    override fun build(ctx: BuildContext): BuildResult {
        val error = authError().ifEmpty { tlsError() }
        if (error.isNotEmpty()) return BuildResult(JsonObject(), error)
        val obj = baseBuild(ctx)
        writeClientOptions(obj)
        obj["tls"] = tls.build(ctx.copy(skipCert = false))
        return BuildResult(obj)
    }

    private fun writeClientOptions(obj: JsonObject) {
        obj["type"] = type
        obj["username"] = username
        obj["password"] = password
        if (path.isNotEmpty()) obj["path"] = path
        if (version != 0) obj["version"] = version
        if (disable_version_fallback) obj["disable_version_fallback"] = true
    }
}
