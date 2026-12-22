package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.outbound.json.JsonArray
import org.junit.Assert.*
import org.junit.Test

class YouTubeFallbackTest {
    private val youtube = "com.google.android.youtube"

    @Test fun onlySelectedNativeYouTubeOnAutoVless() {
        for (mode in AlinkTrafficMode.entries) {
            for (type in listOf("vless", "vmess", "trojan", "wireguard", "autoselector")) {
                for (apps in listOf(setOf(youtube), setOf("com.android.chrome"), emptySet())) {
                    val rule = AlinkRouting.youtubeFallback(type, mode, apps)
                    assertEquals(mode == AlinkTrafficMode.AUTO && type == "vless" && youtube in apps, rule != null)
                }
            }
        }
    }

    @Test fun serializedRejectIsScopedAndNeverDrops() {
        val json = AlinkRouting.youtubeFallback("vless", AlinkTrafficMode.AUTO, setOf(youtube, "com.android.chrome"))!!
            .toConfigJson(null)
        assertEquals("reject", json["action"])
        assertEquals(true, json["no_drop"])
        assertNotEquals("drop", json["method"])
        assertEquals("udp", json["network"])
        assertEquals(listOf("443"), (json["port"] as JsonArray).map { it.toString() })
        assertEquals(listOf(youtube), (json["package_name"] as JsonArray).strings())
        assertEquals(listOf("googlevideo.com", "youtube.com", "youtubei.googleapis.com"),
            (json["domain_suffix"] as JsonArray).strings())
    }
}
