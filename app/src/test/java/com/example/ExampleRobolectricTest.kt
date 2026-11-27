package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app metadata and Firebase resources are configured`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("VELTRIX", context.getString(R.string.app_name))
        assertTrue(context.getString(R.string.default_web_client_id).isNotBlank())
        assertTrue(context.getString(R.string.firestore_database_id).isNotBlank())
    }
}
