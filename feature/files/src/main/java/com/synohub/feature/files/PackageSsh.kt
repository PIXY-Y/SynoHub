package com.synohub.feature.files

import com.jcraft.jsch.*
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.PackageLanIdentity
import kotlinx.coroutines.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64

/** Only a numeric private LAN address is accepted. No DNS rebinding, proxy, forwarded port or public address. */
internal fun privateLanV4(host: String): Boolean {
    val parts = host.split('.')
    if (parts.size != 4 || parts.any { !it.matches(Regex("0|[1-9][0-9]{0,2}")) }) return false
    val n = parts.map(String::toInt)
    return n.all { it in 0..255 } && (n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] in 16..31)
}

internal fun fingerprint(key: ByteArray): String = "SHA256:" +
    Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))

internal data class ObservedKey(val fingerprint: String, val algorithm: String)

/** A missing pin is a discovery-only connection: check() always denies SSH authentication. */
internal class PackageHostKeys(private val target: String, private val pin: String?) : HostKeyRepository {
    var observed: ObservedKey? = null; private set
    var trusted: Boolean = false; private set
    override fun check(host: String, key: ByteArray): Int {
        trusted = false
        if (host != target || key.isEmpty()) return HostKeyRepository.CHANGED
        val value = fingerprint(key)
        observed = ObservedKey(value, HostKey(host, key).type)
        trusted = pin != null && pin == value
        return if (trusted) HostKeyRepository.OK else HostKeyRepository.CHANGED
    }
    override fun add(key: HostKey?, ui: UserInfo?) = Unit
    override fun remove(host: String?, type: String?) = Unit
    override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
    override fun getKnownHostsRepositoryID() = "SynoHub:LAN"
    override fun getHostKey() = emptyArray<HostKey>()
    override fun getHostKey(host: String?, type: String?) = emptyArray<HostKey>()
}

private fun newSession(host: String, user: String, keys: PackageHostKeys): Session {
    require(privateLanV4(host))
    return JSch().apply { hostKeyRepository = keys }.getSession(user, host, 22).apply {
        setConfig("StrictHostKeyChecking", "yes")
        setConfig("PreferredAuthentications", "password")
        // Android supports these in its platform providers; never negotiate SHA-1 ssh-rsa.
        setConfig("server_host_key", "ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256")
        setConfig("kex", "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,diffie-hellman-group14-sha256")
        setConfig("NumberOfPasswordPrompts","1")
        setServerAliveInterval(15000)
    }
}

internal suspend fun probePackageKey(host: String): ObservedKey = withContext(Dispatchers.IO) {
    val keys = PackageHostKeys(host, null)
    val session = newSession(host, "key-check", keys)
    try {
        try { session.connect(7000) } catch (e: JSchException) {
            if (keys.observed == null) throw IllegalStateException("SSH:22 · " + (e.message ?: "connection failed"))
        }
        checkNotNull(keys.observed)
    } finally { session.disconnect() }
}

internal class PackageUser(private val gate: PackageHostKeys, private val password: () -> String) : UserInfo {
    override fun getPassword() = if (gate.trusted) password() else null
    override fun promptPassword(message: String?) = gate.trusted
    override fun getPassphrase(): String? = null
    override fun promptPassphrase(message: String?) = false
    override fun promptYesNo(message: String?) = false
    override fun showMessage(message: String?) = Unit
}

private class LimitedOutput: OutputStream() {
    private val bytes = ByteArrayOutputStream()
    override fun write(b: Int) { if (bytes.size() < 8192) bytes.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { bytes.write(b, off, minOf(len, 8192-bytes.size())) }
    fun value() = bytes.toString("UTF-8").trim()
}

private data class RemoteResult(val code: Int, val output: String)
private suspend fun Session.run(command: String, input: InputStream? = null, limit: Long = 60000): RemoteResult {
    val channel = openChannel("exec") as ChannelExec
    val out = LimitedOutput()
    try {
        channel.setPty(false); channel.setCommand(command); channel.setInputStream(input)
        channel.setOutputStream(out); channel.setErrStream(object:OutputStream(){override fun write(b:Int){};override fun write(b:ByteArray,off:Int,len:Int){} })
        channel.connect(7000)
        // A command timeout is a reportable failure, not cancellation of the Compose caller.
        if (withTimeoutOrNull(limit) { while (!channel.isClosed) delay(80); true } != true)
            throw java.io.IOException("SSH command timed out; refresh the package status in DSM")
        return RemoteResult(channel.exitStatus, out.value())
    } finally { channel.disconnect() }
}

private val tempDir = Regex("/tmp/synohub-install\\.[a-zA-Z0-9]{10}")
private val sha = Regex("[a-f0-9]{64}")
// Only the existing Drive/BT migration fallback uses SSH. Other packages must use Package Center.
internal val sshInstallPackages=setOf(NasInstallPackage.CLOUD,NasInstallPackage.BT)
internal fun verifyStage(dir:String, digest:String) {
    require(tempDir.matches(dir) && sha.matches(digest))
}

internal fun installBundledCommand(dir: String, digest: String): String {
    verifyStage(dir, digest)
    // Root's private copy is the same file that gets hashed and passed to Synology, not a user-swappable path.
    val script = """exec </dev/null; set -eu; umask 077; d=${'$'}(mktemp -d /tmp/synohub-root.XXXXXXXXXX); trap "rm -f -- \"${'$'}d/package.spk\"; rmdir -- \"${'$'}d\"" EXIT; cp -- "${'$'}1" "${'$'}d/package.spk"; printf "%s  %s\n" "${'$'}2" "${'$'}d/package.spk" | sha256sum -c - >/dev/null || exit 65; /usr/syno/bin/synopkg install "${'$'}d/package.spk" """
    return "/usr/bin/sudo -S -p '' -- /bin/sh -c '$script' sh '$dir/package.spk' '$digest'"
}

internal suspend fun sshInstallBundled(client: DsmClient, identity: PackageLanIdentity, pkg: NasInstallPackage,
    pin: String, expectedDigest: String, open: ()->InputStream, stage: (String)->Unit) = withContext(Dispatchers.IO) {
    require(pkg in sshInstallPackages)
    check(client.packageInstallAdmin()==true && client.sessionManager.packageLanIdentity()==identity)
    require(sha.matches(expectedDigest))
    val keys = PackageHostKeys(identity.host, pin)
    val session = newSession(identity.host, identity.account, keys)
    val pass = { client.sessionManager.withPackagePassword(identity) { it } }
    session.userInfo = PackageUser(keys, pass)
    var dir = ""
    suspend fun currentPackageState(): String {
        check(keys.trusted && client.sessionManager.packageLanIdentity() == identity)
        return client.cloudPackageStatus(pkg).status.also { check(client.sessionManager.packageLanIdentity() == identity) }
    }
    suspend fun privileged(command: String): RemoteResult {
        check(keys.trusted && client.sessionManager.packageLanIdentity()==identity)
        val bytes = (pass()+"\n").toByteArray()
        return try { ByteArrayInputStream(bytes).use { session.run(command, it, 600_000) } } finally { bytes.fill(0) }
    }
    try {
        try { session.connect(8000) } catch (e: JSchException) {
            if (keys.observed != null && !keys.trusted) error("SSH host key changed; installation stopped before authentication")
            throw e
        }
        check(keys.trusted)
        check(session.run("uname -m").let { it.code==0 && it.output=="x86_64" }) { "This SPK requires an x86_64 NAS" }
        val created = session.run("umask 077; mktemp -d /tmp/synohub-install.XXXXXXXXXX")
        check(created.code==0 && tempDir.matches(created.output)) { "Cannot allocate a private NAS staging directory" }
        dir=created.output
        stage(com.synohub.core.dsm.bi("正在传送已校验的 SPK…","Uploading verified SPK…"))
        open().use { check(session.run("umask 077; cat > '$dir/package.spk'", it, 600_000).code == 0) { "SPK upload failed" } }
        stage(com.synohub.core.dsm.bi("NAS 正在校验并安装…","NAS is verifying and installing…"))
        val install=privileged(installBundledCommand(dir,expectedDigest))
        check(install.code==0) { "DSM synopkg install: exit ${install.code}; check Package Center" }
        var state=currentPackageState()
        if(state=="stopped") {
            val started=privileged("/usr/bin/sudo -S -p '' -- /bin/sh -c 'exec </dev/null; exec /usr/syno/bin/synopkg start ${pkg.id}'")
            check(started.code==0) { "DSM synopkg start: exit ${started.code}" }
        }
        repeat(15) {
            if(state=="running") return@withContext
            delay(1000)
            state=currentPackageState()
        }
        check(state=="running") { "DSM has not confirmed running: $state" }
    } finally {
        try { if(tempDir.matches(dir) && session.isConnected) withContext(NonCancellable) {
            runCatching { session.run("rm -f -- '$dir/package.spk'; rmdir -- '$dir'", limit=5000) }
        } } finally { session.disconnect() }
    }
}
