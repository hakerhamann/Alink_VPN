package io.nekohasekai.sagernet.route

/** Expected policy of a dual-exit profile. A classification is not proof of egress. */
internal object BrowserSites {
    val ru = listOf(
        "ru", "su", "xn--p1ai", "yastatic.net", "yandex.net", "yandex.com", "yandexcloud.net",
        "ozonusercontent.com", "ozon.com", "wbstatic.net", "wbbasket.net", "kinopoisk.com",
        "vk.com", "vk.me", "vkvideo.ru", "vkuseraudio.net", "userapi.com", "vk-cdn.net",
        "rutube.video", "avito.st", "dzeninfra.ru", "sberbank.com", "tinkoff.com", "alfabank.com",
    )
    val global = listOf(
        "youtube.com", "youtu.be", "youtube-nocookie.com", "ytimg.com", "googlevideo.com",
        "youtubei.googleapis.com", "yt3.ggpht.com", "accounts.google.com",
        "telegram.org", "telegram.me", "t.me", "telegram-cdn.org", "telegra.ph",
        "instagram.com", "cdninstagram.com", "facebook.com", "fbcdn.net", "facebook.net",
        "chatgpt.com", "openai.com", "oaistatic.com", "oaiusercontent.com", "auth0.com",
        "whatsapp.com", "whatsapp.net", "discord.com", "discord.gg", "discordapp.com", "discordapp.net",
        "x.com", "twitter.com", "twimg.com", "t.co", "tiktok.com", "tiktokcdn.com", "tiktokv.com",
        "spotify.com", "scdn.co", "spotifycdn.com", "reddit.com", "redd.it", "redditmedia.com", "redditstatic.com",
    )
    fun expected(host: String): String? {
        val name = host.lowercase().trimEnd('.')
        fun matches(suffix: String) = name == suffix || name.endsWith(".$suffix")
        return when {
            global.any(::matches) -> "GLOBAL"
            ru.any(::matches) -> "RU"
            else -> null
        }
    }
}
