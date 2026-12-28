package app.matrixremote.wifi

import android.annotation.SuppressLint
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

private fun ByteArray.hexText() = joinToString("") { "%02x".format(it) }
fun fingerprint(c: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(c.encoded).hexText()

/** شهادة التلفزيون تغيّرت عن وقت الإقران: جهاز آخر على نفس العنوان، أو تلفزيون رجع لضبط المصنع. */
class PinMismatch : CertificateException("tv certificate changed")

/**
 * التلفزيونات توقّع شهادتها بنفسها، فلا توجد جهة تضمنها. نقبل الشهادة عند الإقران فقط، والمستخدم واقف أمام
 * التلفزيون ويوافق عليه، وبعدها لا نقبل غيرها.
 */
@SuppressLint("CustomX509TrustManager")
class PinTrust(private val expected: String) : X509TrustManager {
    @Volatile var seen: X509Certificate? = null
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        val c = chain.firstOrNull() ?: throw CertificateException("no certificate")
        if (expected.isNotEmpty() && fingerprint(c) != expected) throw PinMismatch()
        seen = c
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = throw CertificateException("client only")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/** مفتاح هذا الموبايل عند تلفزيونات أندرويد. يُنشأ مرة ولا يغادر الموبايل. */
@Serializable
data class TvIdentity(val key: String = "", val certificate: String = "") {
    val isEmpty: Boolean get() = key.isEmpty()

    fun certificate(): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(decode(certificate))) as X509Certificate

    private fun privateKey(): PrivateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(decode(key)))

    fun sslContext(trust: PinTrust): SSLContext {
        val chain = arrayOf(certificate())
        val private = privateKey()
        val keys = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
            override fun getCertificateChain(alias: String?) = chain
            override fun getPrivateKey(alias: String?) = private
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf(keys), arrayOf(trust), null) }
    }

    companion object {
        private const val ALIAS = "remote"
        private fun decode(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
        private fun encode(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)

        fun create(): TvIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            return TvIdentity(encode(pair.private.encoded), encode(selfSigned(pair.public.encoded, pair.private)))
        }

        /** X.509 v3 موقعة ذاتيًا بأقل حقول مطلوبة. */
        private fun selfSigned(publicKey: ByteArray, key: PrivateKey): ByteArray {
            // sha256WithRSAEncryption ثم commonName.
            val algorithm = der(0x30, der(0x06, bytes(0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x0B)), der(0x05))
            val name = der(0x30, der(0x31, der(0x30, der(0x06, bytes(0x55, 0x04, 0x03)), der(0x0C, "Remote Control".encodeToByteArray()))))
            // ساعة التلفزيون قد تكون غلط، فالمدة واسعة من الناحيتين.
            val dates = der(0x30, der(0x17, "000101000000Z".encodeToByteArray()), der(0x18, "20990101000000Z".encodeToByteArray()))
            val serial = der(0x02, BigInteger.valueOf(System.currentTimeMillis()).toByteArray())
            val body = der(0x30, der(0xA0, der(0x02, bytes(2))), serial, algorithm, name, dates, name, publicKey)
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(key)
                update(body)
                sign()
            }
            return der(0x30, body, algorithm, der(0x03, bytes(0) + signature))
        }

        private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val body = parts.fold(ByteArray(0)) { a, b -> a + b }
            val n = body.size
            val length = when {
                n < 0x80 -> bytes(n)
                n < 0x100 -> bytes(0x81, n)
                else -> bytes(0x82, n shr 8, n and 0xFF)
            }
            return bytes(tag) + length + body
        }
    }
}
