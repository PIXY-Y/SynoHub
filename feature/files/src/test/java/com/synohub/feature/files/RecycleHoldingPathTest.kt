package com.synohub.feature.files

import org.junit.Assert.*
import org.junit.Test

class RecycleHoldingPathTest {
    @Test fun onlyInternalHoldingComponentIsHidden() {
        val p="/home/.synohub-0123456789abcdef0123456789abcdef"
        assertTrue(isRecycleHoldingPath(p));assertTrue(isRecycleHoldingPath("$p/IMG.jpg"))
        assertFalse(isRecycleHoldingPath("${p}_album"));assertFalse(isRecycleHoldingPath("/home/.synohub-notes"))
        assertFalse(isRecycleHoldingPath("/home/report.docx"))
    }
}
