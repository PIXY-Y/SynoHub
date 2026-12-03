package com.synohub.feature.files

import com.synohub.core.dsm.bi

internal data class CloudProvider(val id: String, val zh: String, val en: String) {
    val name: String get() = bi(zh, en)
}

internal val cloudProviders = listOf(
    CloudProvider("baidu", "百度网盘", "Baidu Netdisk"),
    CloudProvider("quark", "夸克网盘", "Quark Drive"),
)

internal enum class CloudProviderAction { CHECK_PACKAGE, ADD_ACCOUNT, SET_UP_QUARK, UNAVAILABLE }

internal fun CloudProvider.action(worker: WorkerInfo?): CloudProviderAction = when {
    worker == null -> CloudProviderAction.CHECK_PACKAGE
    id in worker.providers -> CloudProviderAction.ADD_ACCOUNT
    id == "quark" && worker.quarkSetup -> CloudProviderAction.SET_UP_QUARK
    else -> CloudProviderAction.UNAVAILABLE
}

internal fun newCloudAlias(provider: String, occupied: List<String>): String =
    if (provider !in occupied) provider else generateSequence(2) { it + 1 }
        .map { "$provider-$it" }.first { it !in occupied }
