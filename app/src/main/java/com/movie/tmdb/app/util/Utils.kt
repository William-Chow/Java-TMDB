package com.movie.tmdb.app.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

object Utils {

    /** TMDB's image CDN; append a size (w185, w342, w500) and the file path. */
    const val IMAGE_BASE_URL = "https://image.tmdb.org/t/p/"

    /** Streaming service logos are tiny squares; w92 is the smallest size TMDB serves. */
    const val LOGO_URL = "https://image.tmdb.org/t/p/w92"

    const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=com.movie.tmdb.app"

    /** TMDB's page for a film or series: where-to-watch links, and where to fix its data. */
    fun tmdbUrl(type: com.movie.tmdb.app.model.MediaType, id: Int) = "https://www.themoviedb.org/${type.path}/$id"

    fun tmdbPersonUrl(id: Int) = "https://www.themoviedb.org/person/$id"

    // Check Internet Connection. Asks about the capability rather than the transport, so
    // Ethernet, Bluetooth tethering and anything else that reaches the internet counts too.
    fun getConnectionType(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val capabilities = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
