package com.synohub.feature.files

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RecyclePreferenceTest {
    @Test fun freshAccountUsesRecycleAndOptOutIsScopedToItsOwner() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val owner = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        try {
            assertTrue(RecyclePreference.isEnabled(context, owner))
            RecyclePreference.setEnabled(context, owner, false)
            assertFalse(RecyclePreference.isEnabled(context, owner))
            assertTrue(RecyclePreference.isEnabled(context, other))
            RecyclePreference.setEnabled(context, owner, true)
            assertTrue(RecyclePreference.isEnabled(context, owner))
        } finally {
            context.getSharedPreferences("synohub_recycle_on_delete", Context.MODE_PRIVATE).edit().remove(owner).apply()
        }
    }
}
