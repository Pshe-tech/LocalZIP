package com.aistudio.sevenzipmobile

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainActivityIntentSecurityRobolectricTest {

    private val appPackage: String
        get() = ApplicationProvider.getApplicationContext<Context>().packageName

    @Test
    fun `MainActivity rejects external ACTION_VIEW with file scheme and own FileProvider without read grant`() {
        val maliciousIntents = listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("file:///sdcard/Download/untrusted.zip")),
            Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com/archive.zip")),
            Intent(Intent.ACTION_VIEW, Uri.parse("content:///missing_authority.zip")),
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("content://$appPackage.fileprovider/preview_cache/active_slot.zip"),
            ),
        )

        for (evilIntent in maliciousIntents) {
            Robolectric.buildActivity(MainActivity::class.java, evilIntent).use { controller ->
                controller.create()
                val outState = Bundle()
                controller.saveInstanceState(outState)
                assertNull(
                    "Expected untrusted onCreate intent URI ${evilIntent.data} to be rejected by MainActivity",
                    outState.getString("pending_external_archive_uri"),
                )
            }
            Robolectric.buildActivity(MainActivity::class.java).use { controller ->
                controller.create()
                controller.newIntent(evilIntent)
                val outState = Bundle()
                controller.saveInstanceState(outState)
                assertNull(
                    "Expected untrusted onNewIntent URI ${evilIntent.data} to be rejected by MainActivity",
                    outState.getString("pending_external_archive_uri"),
                )
            }
        }
    }

    @Test
    fun `MainActivity accepts external ACTION_VIEW content URI from third-party SAF provider and granted own FileProvider`() {
        val safUri = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Farchive.zip"
        val safIntent = Intent(Intent.ACTION_VIEW, Uri.parse(safUri))
        Robolectric.buildActivity(MainActivity::class.java, safIntent).use { controller ->
            controller.create()
            val outState = Bundle()
            controller.saveInstanceState(outState)
            assertEquals(safUri, outState.getString("pending_external_archive_uri"))
        }

        val grantedOwnUri = "content://$appPackage.fileprovider/preview_cache/nested.zip"
        val clipIntent = Intent(Intent.ACTION_VIEW).apply {
            clipData = ClipData.newRawUri("nested", Uri.parse(grantedOwnUri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Robolectric.buildActivity(MainActivity::class.java, clipIntent).use { controller ->
            controller.create()
            val outState = Bundle()
            controller.saveInstanceState(outState)
            assertEquals(grantedOwnUri, outState.getString("pending_external_archive_uri"))
        }
    }
}
