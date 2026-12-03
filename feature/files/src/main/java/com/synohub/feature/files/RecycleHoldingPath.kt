package com.synohub.feature.files

// Backend-held entries (and children) must not reappear in the ordinary Files view.
private val holdingComponent = Regex("""(?:^|/)\.synohub-[0-9a-f]{32}(?:/|$)""")
internal fun isRecycleHoldingPath(path: String): Boolean = holdingComponent.containsMatchIn(path)
