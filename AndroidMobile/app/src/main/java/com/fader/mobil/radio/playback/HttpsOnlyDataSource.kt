package com.fader.mobil.radio.playback

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.fader.mobil.radio.RadioUrlPolicy
import java.io.IOException

/**
 * HTTPS-only gate at the data-source layer.
 *
 * Every request the radio player makes goes through this factory: progressive
 * streams, HLS manifests, HLS media segments and HLS AES-128 key requests. The
 * check runs before opening and again on the resolved URI, which covers HTTP
 * redirects. It is deliberately independent from the NAS networking code.
 */
@UnstableApi
class HttpsOnlyDataSourceFactory(
    private val delegate: DataSource.Factory,
) : DataSource.Factory {

    override fun createDataSource(): DataSource = HttpsOnlyDataSource(delegate.createDataSource())
}

@UnstableApi
class HttpsOnlyDataSource(
    private val delegate: DataSource,
) : DataSource {

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        requireSecure(dataSpec.uri)
        val length = delegate.open(dataSpec)
        requireSecure(delegate.uri)
        RadioDiagnostics.log(
            "datasource open host=${RadioDiagnostics.endpoint(dataSpec.uri.toString())} " +
                "length=$length",
        )
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate.read(buffer, offset, length)

    override fun getUri(): Uri? = delegate.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun close() {
        delegate.close()
    }

    private fun requireSecure(uri: Uri?) {
        if (!RadioUrlPolicy.isSecure(uri?.toString())) {
            RadioDiagnostics.warn(
                "datasource rejected insecure host=${RadioDiagnostics.endpoint(uri?.toString())}",
            )
            throw IOException("insecure radio request")
        }
    }
}
