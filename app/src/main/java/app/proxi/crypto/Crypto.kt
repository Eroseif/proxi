package app.proxi.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption built only from standard, reviewed primitives of the Android platform:
 * ECDH on P-256, HKDF-SHA256 (RFC 5869) and AES-256-GCM. No custom algorithms.
 *
 * Identity: a P-256 key pair created on first launch. The private key is stored encrypted by a key that
 * lives in the Android Keystore. A person's ID is the first 128 bits of SHA-256(public key), so an ID
 * cannot be claimed without the matching private key.
 *
 * Each message is sealed to the recipient's public key using a fresh ephemeral key plus the sender's
 * identity key (so the recipient knows who really sent it). Not a full double ratchet: there is no
 * forward secrecy against later theft of a long-term private key.
 */
object Crypto {
    class Identity(val priv: PrivateKey, val pub: ByteArray) {
        val id: String = idOf(pub)
    }

    class Opened(val senderId: String, val senderPub: ByteArray, val plaintext: ByteArray)

    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAP_ALIAS = "proxi_identity_wrap"
    private val random = SecureRandom()
    private val ecParams: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
    }

    @Volatile
    private var cached: Identity? = null

    fun idOf(pub: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(pub).take(16).joinToString("") { "%02x".format(it) }

    fun identity(context: Context): Identity = cached ?: synchronized(this) {
        cached ?: loadOrCreate(context.applicationContext).also { cached = it }
    }

    // ---------- identity storage ----------
    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun loadOrCreate(context: Context): Identity {
        val privFile = File(context.filesDir, "identity.bin")
        val pubFile = File(context.filesDir, "identity.pub")
        if (privFile.exists() && pubFile.exists()) {
            try {
                val raw = privFile.readBytes()
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
                val pkcs8 = cipher.doFinal(raw, 12, raw.size - 12)
                val priv = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
                return Identity(priv, pubFile.readBytes())
            } catch (e: Exception) {
                // unreadable (for example the keystore was reset): create a new identity below
            }
        }
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val pair = generator.generateKeyPair()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val ct = cipher.doFinal(pair.private.encoded)
        privFile.writeBytes(cipher.iv + ct)
        val pub = encodePub(pair.public)
        pubFile.writeBytes(pub)
        return Identity(pair.private, pub)
    }

    // ---------- keys ----------
    private fun encodePub(key: PublicKey): ByteArray {
        val w = (key as ECPublicKey).w
        val out = ByteArray(65)
        out[0] = 4
        fixed(w.affineX, out, 1)
        fixed(w.affineY, out, 33)
        return out
    }

    private fun fixed(v: BigInteger, out: ByteArray, offset: Int) {
        val b = v.toByteArray()
        val start = if (b.size > 32) b.size - 32 else 0
        val len = b.size - start
        System.arraycopy(b, start, out, offset + 32 - len, len)
    }

    private fun decodePub(b: ByteArray): PublicKey {
        require(b.size == 65 && b[0] == 4.toByte()) { "bad public key" }
        val x = BigInteger(1, b.copyOfRange(1, 33))
        val y = BigInteger(1, b.copyOfRange(33, 65))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), ecParams))
    }

    private fun ecdh(priv: PrivateKey, pub: PublicKey): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        return ka.generateSecret()
    }

    /** HKDF-SHA256 with a zero salt, one output block (32 bytes). */
    private fun hkdf(ikm: ByteArray, info: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info)
        mac.update(1.toByte())
        return mac.doFinal()
    }

    private fun gcm(encrypt: Boolean, key: ByteArray, iv: ByteArray, aad: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(data)
    }

    private fun info(eph: ByteArray, senderPub: ByteArray, recipientPub: ByteArray) =
        "PROXI-v1".toByteArray() + eph + senderPub + recipientPub

    // ---------- messages ----------
    /** Layout: 'E', version 1, ephemeral public key (65), sender public key (65), IV (12), ciphertext + tag. */
    fun seal(me: Identity, plaintext: ByteArray, recipientPub: ByteArray): ByteArray {
        val recipient = decodePub(recipientPub)
        val ephPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val ephPub = encodePub(ephPair.public)
        val k1 = ecdh(ephPair.private, recipient)
        val k2 = ecdh(me.priv, recipient)
        val key = hkdf(k1 + k2, info(ephPub, me.pub, recipientPub))
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val aad = "${me.id}|${idOf(recipientPub)}".toByteArray()
        val ct = gcm(true, key, iv, aad, plaintext)
        return byteArrayOf('E'.code.toByte(), 1) + ephPub + me.pub + iv + ct
    }

    /** Returns null if the frame is malformed, not for us, or fails authentication. */
    fun open(me: Identity, frame: ByteArray): Opened? {
        if (frame.size < 2 + 65 + 65 + 12 + 16 || frame[0] != 'E'.code.toByte() || frame[1] != 1.toByte()) return null
        return try {
            val eph = frame.copyOfRange(2, 67)
            val senderPub = frame.copyOfRange(67, 132)
            val iv = frame.copyOfRange(132, 144)
            val ct = frame.copyOfRange(144, frame.size)
            val senderId = idOf(senderPub)
            val k1 = ecdh(me.priv, decodePub(eph))
            val k2 = ecdh(me.priv, decodePub(senderPub))
            val key = hkdf(k1 + k2, info(eph, senderPub, me.pub))
            val plain = gcm(false, key, iv, "$senderId|${me.id}".toByteArray(), ct)
            Opened(senderId, senderPub, plain)
        } catch (e: Exception) {
            null
        }
    }

    // ---------- live game channel ----------
    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    /** AES-256-GCM for small live packets; the caller guarantees a unique 12-byte nonce per packet. */
    fun aeadSeal(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray = gcm(true, key, nonce, ByteArray(0), data)

    fun aeadOpen(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray? = try {
        gcm(false, key, nonce, ByteArray(0), data)
    } catch (e: Exception) {
        null
    }

    // ---------- files (pictures, voice) ----------
    /** Returns the encrypted blob (IV + ciphertext + tag) and its random 256-bit key. */
    fun encryptFile(plain: ByteArray): Pair<ByteArray, ByteArray> {
        val key = ByteArray(32).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        return (iv + gcm(true, key, iv, ByteArray(0), plain)) to key
    }

    fun decryptBlob(blob: ByteArray, key: ByteArray): ByteArray? {
        if (blob.size < 12 + 16) return null
        return try {
            gcm(false, key, blob.copyOfRange(0, 12), ByteArray(0), blob.copyOfRange(12, blob.size))
        } catch (e: Exception) {
            null
        }
    }
}
