package com.fader.mobil.core

import com.fader.mobil.testutil.FinalFields

/** Connects RemoteLibrary to a local test endpoint without any network probe. */
object NasTestSupport {

    private val clientField = RemoteLibrary::class.java
        .getDeclaredField("client").apply { isAccessible = true }

    fun connect(root: String, user: String = "user", pass: String = "pass") {
        FinalFields.set(RemoteLibrary, clientField, WebDavClient(root, user, pass))
    }

    fun disconnect() {
        FinalFields.set(RemoteLibrary, clientField, null)
    }

    fun auth(): String? = RemoteLibrary.authHeader
}
