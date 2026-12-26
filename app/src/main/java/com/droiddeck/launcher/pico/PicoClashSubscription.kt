package com.droiddeck.launcher.pico

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

internal object PicoClashSubscription {
    private const val MAX_REDIRECTS = 5

    fun validate(value: String): URL {
        val trimmed = value.trim()
        require(trimmed.length in 1..8192)
        val uri = URI(trimmed)
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawFragment == null)
        require(uri.port == -1 || uri.port in 1..65535)
        return uri.toURL()
    }

    fun download(
        value: String,
        globalOnly: Boolean = false,
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): String {
        var url = validate(value)
        repeat(MAX_REDIRECTS + 1) { hop ->
            val connection = open(url)
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 12_000
                connection.readTimeout = 15_000
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", "ClashMetaForAndroid/DroidDeck")
                connection.setRequestProperty("Accept", "text/yaml, application/yaml, text/plain, */*")
                connection.setRequestProperty("Accept-Encoding", "identity")
                when (connection.responseCode) {
                    200 -> {
                        require(connection.contentLengthLong <= PicoClashProfile.LIMIT)
                        return connection.inputStream.use { PicoClashProfile.read(it, globalOnly) }
                    }
                    301, 302, 303, 307, 308 -> {
                        require(hop < MAX_REDIRECTS)
                        val location = requireNotNull(connection.getHeaderField("Location"))
                        url = validate(URL(url, location).toExternalForm())
                    }
                    else -> error("Subscription HTTP error")
                }
            } finally {
                connection.disconnect()
            }
        }
        error("Too many redirects")
    }
}