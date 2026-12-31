package nl.shieldremote.app

/** Een app op de Shield. [id] is de package-naam, of de link bij een zelf ingevoerde deep link. */
data class TvApp(
    val id: String,
    val name: String,
    /** Achtergrondkleur van de tegel (ARGB). */
    val color: Long,
    /** Namen waaronder de Shield deze app als actief kan melden. Leeg: starten is niet te controleren. */
    val packages: Set<String>,
    /** Startmethodes, beste eerst. */
    val links: List<String>,
)

/**
 * Google heeft `market://launch?id=` in 2026 grotendeels uitgeschakeld. Directe links gaan daarom voor
 * en de package-methode is de terugval. De links komen uit de documentatie van Home Assistant en
 * meldingen van gebruikers; of ze op een bepaalde Shield werken, blijkt pas uit de gemelde actieve app.
 */
object AppCatalog {
    private fun app(name: String, color: Long, packageName: String, vararg links: String, alias: String? = null) = TvApp(
        id = packageName,
        name = name,
        color = color,
        packages = setOfNotNull(packageName, alias),
        links = links.toList() + listOfNotNull(packageName, alias),
    )

    val all: List<TvApp> = listOf(
        app("Netflix", 0xFFB20710, "com.netflix.ninja", "https://www.netflix.com/title", "netflix://"),
        app("YouTube", 0xFFE62117, "com.google.android.youtube.tv", "https://www.youtube.com", "vnd.youtube.launch://"),
        app("Disney+", 0xFF0B3A8F, "com.disney.disneyplus", "https://www.disneyplus.com", "disneyplus://"),
        app("HBO Max", 0xFF4B1FA8, "com.wbd.stream", "https://play.hbomax.com", "hbomax://deeplink", "https://play.max.com"),
        app("Prime Video", 0xFF0F79AF, "com.amazon.amazonvideo.livingroom", "https://app.primevideo.com", alias = "com.amazon.amazonvideo.livingroom.nvidia"),
        app("Crunchyroll", 0xFFE8641B, "com.crunchyroll.crunchyroid", "crunchyroll://", "https://www.crunchyroll.com"),
        app("GeForce NOW", 0xFF4E8A00, "com.nvidia.tegrazone3", "https://play.geforcenow.com"),
        app("Spotify", 0xFF14833B, "com.spotify.tv.android", "spotify://"),
        app("Plex", 0xFFB97A0A, "com.plexapp.android", "plex://"),
        app("Jellyfin", 0xFF6A4BB5, "org.jellyfin.androidtv", "jellyfin://"),
        app("Kodi", 0xFF157CA8, "org.xbmc.kodi", "kodi://launch", "kodi://"),
        app("Twitch", 0xFF7A3FE0, "tv.twitch.android.app", "twitch://home"),
        app("Apple TV", 0xFF3A3A3C, "com.apple.atve.androidtv.appletv", "https://tv.apple.com"),
        app("YouTube Music", 0xFFB3001B, "com.google.android.youtube.tvmusic", "https://music.youtube.com"),
        app("NPO Start", 0xFFD9500B, "nl.uitzendinggemist", "https://npo.nl/start"),
        app("Videoland", 0xFFC4122F, "nl.rtl.videoland.v2", "videoland-v2://"),
        app("Ziggo GO", 0xFFD9730D, "com.ziggo.tv", "ziggogo://"),
        app("SkyShowtime", 0xFF3B2A8C, "com.skyshowtime.skyshowtime.google", "https://www.skyshowtime.com/deeplink"),
        app("Viaplay", 0xFFB3123F, "com.viaplay.android", "viaplay://deeplink"),
        app("Stremio", 0xFF5A3E9E, "com.stremio.one", "stremio:///"),
        app("VLC", 0xFFD96B00, "org.videolan.vlc", "vlc://"),
        app("Steam Link", 0xFF1B3A57, "com.valvesoftware.steamlink", "steamlink://"),
    )

    val defaults: List<TvApp> = all.take(9)

    fun byId(id: String): TvApp? = all.find { it.id == id }

    /** Vindt ook een bekende app die zich onder een andere package-naam meldt. */
    fun byPackage(packageName: String): TvApp? = all.find { packageName in it.packages }

    fun custom(name: String, target: String): TvApp {
        val isLink = ':' in target
        return TvApp(target, name, 0xFF2F4A3A, if (isLink) emptySet() else setOf(target), listOf(target))
    }
}

fun isLaunchable(target: String): Boolean =
    target.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")) ||
        target.matches(Regex("[A-Za-z][A-Za-z0-9+.-]*:\\S+"))
