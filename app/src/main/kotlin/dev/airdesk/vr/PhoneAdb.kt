package dev.airdesk.vr

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.android.AdbMdns
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.math.BigInteger
import java.security.Key
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.security.auth.x500.X500Principal

/** On-device TLS ADB helper (ported from Batash VR's ChatGPT update) used only to start DisplayBridge/ShellService. */
internal class PhoneAdb(context: Context) : AbsAdbConnectionManager() {
    private val key: PrivateKey
    private val cert: Certificate

    init {
        api = Build.VERSION.SDK_INT
        setTimeout(8, TimeUnit.SECONDS)
        hostAddress = "127.0.0.1"
        val prefs = context.applicationContext.getSharedPreferences(PREF_IDENTITY, Context.MODE_PRIVATE)
        val ks = store()
        if (!ks.containsAlias(ALIAS)) {
            val gen = KeyGenerator.getInstance("AES", "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            gen.generateKey()
            prefs.edit().clear().commit()
        }
        val wrappingKey: Key = ks.getKey(ALIAS, null)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (prefs.contains("wrapped")) {
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, decode(prefs, "iv")))
            val raw = cipher.doFinal(decode(prefs, "wrapped"))
            try {
                key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(raw))
            } finally {
                raw.fill(0)
            }
            cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(decode(prefs, "certificate")))
        } else {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val pair = kpg.generateKeyPair()
            key = pair.private
            val subject = X500Principal("CN=VYRA")
            val now = System.currentTimeMillis()
            cert = JcaX509CertificateConverter().getCertificate(
                JcaX509v3CertificateBuilder(
                    subject,
                    BigInteger.valueOf(now),
                    Date(now - 86_400_000L),
                    Date(now + 315_360_000_000L),
                    subject,
                    pair.public,
                ).build(JcaContentSignerBuilder("SHA256withRSA").build(key)),
            )
            cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
            val raw = key.encoded
            try {
                val ok = prefs.edit()
                    .putString("wrapped", encode(cipher.doFinal(raw)))
                    .putString("iv", encode(cipher.iv))
                    .putString("certificate", encode(cert.encoded))
                    .commit()
                if (!ok) throw IOException("Could not save wireless ADB identity")
            } finally {
                raw.fill(0)
            }
        }
    }

    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "VYRA"

    fun launch(context: Context, connectPort: Int, session: UUID) {
        val port = if (connectPort > 0) connectPort else discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT)
        if (!connect(port)) throw IOException("Connection failed")
        val path = context.applicationInfo.sourceDir
        if (!Regex("/data/app/[A-Za-z0-9_./~=+\\-]+/base[.]apk").matches(path)) {
            throw IOException("Invalid package path")
        }
        val cmd = "CLASSPATH=$path app_process /system/bin dev.airdesk.vr.DisplayBridge ${context.packageName} $session"
        openStream("shell:$cmd").use { stream ->
            val buf = ByteArray(512)
            while (!stream.isClosed && stream.read(buf, 0, buf.size) > 0) {
                // Keep stream open until DisplayBridge attaches and exits or client disconnects.
            }
        }
    }

    companion object {
        private const val ALIAS = "VYRA wireless debugging"
        private const val PREF_IDENTITY = "identity"

        private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

        private fun decode(prefs: android.content.SharedPreferences, key: String): ByteArray =
            Base64.decode(prefs.getString(key, ""), Base64.NO_WRAP)

        fun forget(context: Context) {
            store().deleteEntry(ALIAS)
            context.applicationContext.getSharedPreferences(PREF_IDENTITY, Context.MODE_PRIVATE).edit().clear().commit()
        }

        fun discover(context: Context, serviceType: String): Int {
            val ports = ArrayBlockingQueue<Int>(1)
            val discovery = AdbMdns(context.applicationContext, serviceType) { _, port ->
                if (port > 0) ports.offer(port)
            }
            discovery.start()
            return try {
                ports.poll(6, TimeUnit.SECONDS) ?: throw IOException("No local endpoint")
            } finally {
                discovery.stop()
            }
        }
    }
}
