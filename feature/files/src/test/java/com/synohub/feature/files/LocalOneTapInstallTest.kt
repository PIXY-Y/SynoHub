package com.synohub.feature.files

import com.jcraft.jsch.HostKeyRepository
import org.junit.Assert.*
import org.junit.Test

class LocalOneTapInstallTest {
    private fun rsa(extra: Int) = byteArrayOf(0,0,0,7) + "ssh-rsa".toByteArray() + byteArrayOf(0,0,0,1,extra.toByte())
    @Test fun firstContactRejectsAuthAndShowsOpenSshFingerprint() {
        val host="192.168.1.50";val raw=rsa(7);val probe=PackageHostKeys(host,null)
        assertEquals(HostKeyRepository.CHANGED,probe.check(host,raw))
        assertFalse(probe.trusted);assertEquals("ssh-rsa",probe.observed!!.algorithm)
        val pin=probe.observed!!.fingerprint
        assertTrue(pin.startsWith("SHA256:"));assertFalse(pin.endsWith("="))
        val pinned=PackageHostKeys(host,pin)
        var reads = 0
        val auth=PackageUser(pinned){reads++; "fixture"}
        assertFalse(auth.promptPassword(""));assertNull(auth.getPassword());assertEquals(0,reads)
        assertEquals(HostKeyRepository.OK,pinned.check(host,raw));assertTrue(pinned.trusted)
        assertTrue(auth.promptPassword(""));assertEquals("fixture",auth.getPassword());assertEquals(1,reads)
        assertEquals(HostKeyRepository.CHANGED,pinned.check(host,rsa(8)));assertFalse(pinned.trusted)
        assertNull(auth.getPassword());assertEquals(1,reads)
        assertEquals(HostKeyRepository.CHANGED,pinned.check("192.168.1.60",raw));assertFalse(pinned.trusted)
    }
    @Test fun routeMustBePrivateNumericV4() {
        listOf("10.0.0.2","192.168.1.1","172.16.0.1","172.31.255.254").forEach{assertTrue(it,privateLanV4(it))}
        listOf("127.0.0.1","8.8.8.8","172.32.0.1","::1","nas.test","10.0.0.999","10.00.0.7","10.0.0.1:22").forEach{assertFalse(it,privateLanV4(it))}
    }
    @Test fun rootOnlyInstallsItsVerifiedCopyAndRejectsNonGeneratedInput() {
        val dir="/tmp/synohub-install.abc1234567";val hash="af".repeat(32)
        val command=installBundledCommand(dir,hash)
        assertTrue(command.contains("exec </dev/null"));assertTrue(command.contains("sha256sum -c"))
        assertTrue(command.indexOf("sha256sum")<command.indexOf("/usr/syno/bin/synopkg install"))
        assertTrue(command.contains("umask 077"));assertTrue(command.contains("trap "));assertFalse(command.contains("set-publisher"))
        assertThrows(IllegalArgumentException::class.java){installBundledCommand("/tmp/bad';",hash)}
        assertThrows(IllegalArgumentException::class.java){installBundledCommand(dir,"../etc/shadow")}
        assertEquals(setOf("SynoHubBT","SynoHubOpenList"),sshInstallPackages.map{it.id}.toSet())
        assertFalse(NasInstallPackage.CONNECT in sshInstallPackages);assertFalse(NasInstallPackage.RECYCLE in sshInstallPackages)
    }
}
