package com.synohub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

// Closing an idle TLS connection can send a TLS close_notify, which is network I/O.
internal suspend fun closeSessionConnections(http: OkHttpClient) = withContext(Dispatchers.IO) {
    http.connectionPool.evictAll()
}
