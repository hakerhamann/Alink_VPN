package io.nekohasekai.sagernet.bg.test

import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.CoreRuntime
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.ui.AlinkHealth
import io.throneproj.mobile.Mobile
import io.throneproj.mobile.ServiceTestHandler

/** Bounded HTTPS checks made by the candidate's own outbound, before the selector ranks it. */
internal class AlinkRegionRunner(session: TestSession) : LatencySweep(session) {
    private val network = SagerNet.underlyingNetwork
    private val document = definitions(
        DataStore.alinkRuProbe, DataStore.alinkRuIp, DataStore.alinkGlobalProbe, DataStore.alinkGlobalIp
    )

    override fun start(probe: TestProbe, batch: List<ProxyEntity>, emit: (ProbeResult) -> Unit, done: () -> Unit) {
        val request = probe.request().apply {
            timeoutMs = 5000
            maxConcurrency = 3
            serviceChecks = document
            skipIPInfo = true
        }
        Mobile.startServiceTest(CoreRuntime.platform, request, object : ServiceTestHandler {
            override fun onResult(tag: String?, resultJSON: String?, error: String?) = guarded {
                val id = probe.profileOf(tag) ?: return@guarded
                emit(ProbeResult(id, error = error.orEmpty(), service = resultJSON.orEmpty()))
            }

            override fun onDone() = guarded(done)
        })
    }

    override fun report(results: List<ProbeResult>) {
        if (network == null || network != SagerNet.underlyingNetwork) return
        val now = System.currentTimeMillis() / 1000
        for (result in results) {
            if (!result.measured || result.error.isNotEmpty()) continue
            val payload = JsonInput.parseObjectOrNull(result.service) ?: continue
            val checks = payload.array("checks").mapNotNull { it as? JsonObject }
            if (checks.map { it.string("id") }.toSet() != setOf("ru", "global")) continue
            val quality = checks.count { it.string("status") == "available" }
            DataStore.configurationStore.putString(key(result.profileId), "$now:$quality")
        }
    }

    override fun invalid(profileId: Long, reason: String): ProbeResult =
        ProbeResult(profileId, error = reason, measured = false)

    companion object {
        private fun key(profileId: Long) = "alink_regional_${SagerNet.underlyingNetwork?.networkHandle}_$profileId"

        fun quality(profileId: Long): Int {
            if (SagerNet.underlyingNetwork == null) return -1
            val value = DataStore.configurationStore.getString(key(profileId)) ?: return -1
            val at = value.substringBefore(':').toLongOrNull() ?: return -1
            val age = System.currentTimeMillis() / 1000 - at
            if (age !in 0..1800) return -1
            return value.substringAfter(':').toIntOrNull()?.takeIf { it in 0..2 } ?: -1
        }

        fun definitions(ruUrl: String, ruIp: String, globalUrl: String, globalIp: String): String {
            fun check(id: String, url: String, ip: String): JsonObject {
                val expected = requireNotNull(AlinkHealth.ipv4(ip, trace = false)).replace(".", "\\.")
                val body = if (id == "ru") "^\\s*$expected\\s*$" else "(?m)^ip=$expected\\r?$"
                return jsonObjectOf(
                    "id" to id, "name" to id.uppercase(), "category" to "routing",
                    "requests" to JsonArray.of(jsonObjectOf(
                        "id" to "exit", "url" to url, "method" to "GET", "max_body" to 4096, "follow" to false,
                    )),
                    "rules" to JsonArray.of(jsonObjectOf(
                        "if" to JsonArray.of(jsonObjectOf("request" to "exit", "status" to JsonArray.of("200"), "body" to body)),
                        "result" to "available",
                    )),
                )
            }
            return jsonObjectOf(
                "version" to 1, "revision" to 1,
                "categories" to JsonArray.of(jsonObjectOf("id" to "routing", "name" to "Routing", "icon" to "route")),
                "checks" to JsonArray.of(check("ru", ruUrl, ruIp), check("global", globalUrl, globalIp)),
            ).toCompact()
        }
    }
}
