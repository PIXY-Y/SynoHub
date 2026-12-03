package com.synohub.feature.files

import org.junit.Assert.*
import org.junit.Test

class CloudProviderCatalogTest {
    private val plain = listOf("baidu")
    private val worker = WorkerInfo(plain, emptyList(), emptyList(), 1L, emptyList(), quarkSetup=true)

    @Test fun onlyTwoProvidersArePresentedEvenWhenThePackageIsNotInstalled() {
        assertEquals(listOf("baidu","quark"), cloudProviders.map { it.id })
        assertTrue(cloudProviders.all { it.action(null)==CloudProviderAction.CHECK_PACKAGE })
    }

    @Test fun noExistingAccountsOrQuarkDependencyRequiredToConnectBaidu() {
        val actions = cloudProviders.associate { it.id to it.action(worker) }
        assertTrue(plain.all { actions[it]==CloudProviderAction.ADD_ACCOUNT })
        assertEquals(CloudProviderAction.SET_UP_QUARK, actions["quark"])
        val quark=cloudProviders.single { it.id=="quark" }
        assertEquals(CloudProviderAction.ADD_ACCOUNT, quark.action(worker.copy(providers=plain+"quark")))
        assertEquals(CloudProviderAction.UNAVAILABLE, quark.action(worker.copy(quarkSetup=false)))
    }

    @Test fun secondAccountGetsANewValidNameWithoutReassigningAnyExistingAlias() {
        assertEquals("quark", newCloudAlias("quark", listOf("work")))
        val next=newCloudAlias("baidu",listOf("baidu", "baidu-2", "old-account", "baidu-4"))
        assertEquals("baidu-3", next)
        assertTrue(remoteAlias.matches(next))
    }
}
