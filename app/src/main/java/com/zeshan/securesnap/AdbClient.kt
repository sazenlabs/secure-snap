package com.zeshan.securesnap

import android.content.Context
import android.util.Base64
import io.github.muntashirakon.crypto.spake2.Spake2Context
import io.github.muntashirakon.crypto.spake2.Spake2Role
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import org.conscrypt.Conscrypt

// The small part of the ADB protocol needed to pair with this phone's own Wireless debugging and run one
// command. Follows AOSP's adb (pairing_connection.cpp, pairing_auth.cpp, protocol.txt), with libadb-android
// (Muntashir Al-Islam, GPL-3.0-or-later OR Apache-2.0) as the reference. Only ever talks to 127.0.0.1.

private const val HOST = "127.0.0.1"
private const val CONNECT_MS = 3_000
private const val READ_MS = 10_000

/** The phone does not know our key: it was never paired, or the pairing was removed. */
class NotPairedException(cause: Throwable? = null) : IOException("Wireless debugging refused our key", cause)

/** The pairing code was wrong or had expired. */
class WrongCodeException(cause: Throwable? = null) : IOException("The pairing code was not accepted", cause)

/** Our own key, made once and kept in private storage that is never backed up. */
class AdbIdentity private constructor(private val key: PrivateKey, private val certificate: X509Certificate) {

    /** Android's own format for ADB keys, followed by a name to show in the list of paired devices. */
    fun publicKeyText(): ByteArray {
        val public = certificate.publicKey as RSAPublicKey
        val words = KEY_BYTES / 4
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n = public.modulus
        val buffer = ByteBuffer.allocate(3 * 4 + 2 * KEY_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(words)
        buffer.putInt(r32.subtract(n.mod(r32).modInverse(r32)).toInt())
        buffer.put(littleEndian(n))
        buffer.put(littleEndian(BigInteger.ONE.shiftLeft(KEY_BYTES * 8).modPow(BigInteger.valueOf(2), n)))
        buffer.putInt(public.publicExponent.toInt())
        return (Base64.encodeToString(buffer.array(), Base64.NO_WRAP) + " SecureSnap\u0000").toByteArray()
    }

    private fun littleEndian(value: BigInteger): ByteArray {
        val big = value.toByteArray()
        return ByteArray(KEY_BYTES) { i -> if (i < big.size) big[big.size - 1 - i] else 0 }
    }

    /** TLS 1.3 with our key. The phone's certificate is self-signed, so it cannot be checked; it is loopback only. */
    fun tls(): SSLContext {
        val keys = object : X509ExtendedKeyManager() {
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) =
                if (types?.contains("RSA") == true) ALIAS else null
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = null
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) = null
            override fun getCertificateChain(alias: String?) = if (alias == ALIAS) arrayOf(certificate) else null
            override fun getPrivateKey(alias: String?) = if (alias == ALIAS) key else null
        }
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = Unit
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        return SSLContext.getInstance("TLSv1.3", Conscrypt.newProvider())
            .apply { init(arrayOf(keys), arrayOf(trust), SecureRandom()) }
    }

    companion object {
        private const val ALIAS = "key"
        private const val KEY_BYTES = 256

        @Synchronized
        fun load(context: Context): AdbIdentity {
            val keyFile = File(context.noBackupFilesDir, "adb.key")
            val certFile = File(context.noBackupFilesDir, "adb.crt")
            runCatching {
                val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                return AdbIdentity(key, parse(certFile.readBytes()))
            }
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_BYTES * 8) }.generateKeyPair()
            val certificate = selfSigned(pair.private, pair.public.encoded)
            keyFile.writeBytes(pair.private.encoded)
            certFile.writeBytes(certificate)
            return AdbIdentity(pair.private, parse(certificate))
        }

        private fun parse(der: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

        // A minimal self-signed certificate, written by hand because Android has no public API for it.
        private fun selfSigned(key: PrivateKey, publicKeyInfo: ByteArray): ByteArray {
            // 1.2.840.113549.1.1.11, sha256WithRSAEncryption
            val algorithm = der(0x30, byteArrayOf(0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B, 0x05, 0x00))
            // 2.5.4.3, common name
            val name = der(0x30, der(0x31, der(0x30, byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03) + der(0x0C, "Secure Snap".toByteArray()))))
            val validity = der(0x30, der(0x17, "200101000000Z".toByteArray()) + der(0x17, "491231235959Z".toByteArray()))
            val version = der(0xA0, byteArrayOf(0x02, 0x01, 0x02))
            val serial = byteArrayOf(0x02, 0x01, 0x01)
            val body = der(0x30, version + serial + algorithm + name + validity + name + publicKeyInfo)
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(key)
                update(body)
                sign()
            }
            return der(0x30, body + algorithm + der(0x03, byteArrayOf(0) + signature))
        }

        private fun der(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            when {
                content.size < 0x80 -> out.write(content.size)
                content.size < 0x100 -> { out.write(0x81); out.write(content.size) }
                else -> { out.write(0x82); out.write(content.size shr 8); out.write(content.size) }
            }
            out.write(content)
            return out.toByteArray()
        }
    }
}

/** Pairs our key with this phone, using the six-digit code Android shows. */
object AdbPairing {

    private const val VERSION: Byte = 1
    private const val TYPE_SPAKE2: Byte = 0
    private const val TYPE_PEER_INFO: Byte = 1
    private const val PEER_INFO_BYTES = 8192
    private const val MAX_PAYLOAD = 2 * PEER_INFO_BYTES

    fun pair(identity: AdbIdentity, port: Int, code: String) {
        val plain = Socket()
        plain.connect(InetSocketAddress(HOST, port), CONNECT_MS)
        plain.tcpNoDelay = true
        plain.soTimeout = READ_MS
        (identity.tls().socketFactory.createSocket(plain, HOST, port, true) as SSLSocket).use { socket ->
            socket.startHandshake()
            // Ties the code to this TLS connection, so nobody in the middle can reuse the exchange.
            val binding = Conscrypt.exportKeyingMaterial(socket, "adb-label\u0000", null, 64)
            val input = DataInputStream(socket.inputStream)
            val spake = Spake2Context(Spake2Role.Alice, "adb pair client\u0000".toByteArray(), "adb pair server\u0000".toByteArray())
            try {
                send(socket, TYPE_SPAKE2, spake.generateMessage(code.toByteArray() + binding))
                val secret = spake.processMessage(receive(input, TYPE_SPAKE2)) ?: throw WrongCodeException()
                val key = SecretKeySpec(hkdf(secret, "adb pairing_auth aes-128-gcm key".toByteArray(), 16), "AES")
                // Type 0: an ADB public key. The rest of the block stays zero.
                val info = ByteArray(PEER_INFO_BYTES)
                identity.publicKeyText().copyInto(info, 1)
                send(socket, TYPE_PEER_INFO, gcm(Cipher.ENCRYPT_MODE, key, info))
                val answer = try {
                    receive(input, TYPE_PEER_INFO)
                } catch (e: IOException) {
                    // With a wrong code the phone cannot read our block and just hangs up.
                    throw WrongCodeException(e)
                }
                try {
                    gcm(Cipher.DECRYPT_MODE, key, answer)
                } catch (e: java.security.GeneralSecurityException) {
                    throw WrongCodeException(e)
                }
            } finally {
                spake.destroy()
            }
        }
    }

    private fun send(socket: SSLSocket, type: Byte, payload: ByteArray) {
        val header = ByteBuffer.allocate(6).put(VERSION).put(type).putInt(payload.size).array()
        socket.outputStream.write(header + payload)
        socket.outputStream.flush()
    }

    private fun receive(input: DataInputStream, type: Byte): ByteArray {
        val version = input.readByte()
        val got = input.readByte()
        val size = input.readInt()
        if (version != VERSION || got != type || size !in 1..MAX_PAYLOAD) throw IOException("Unexpected pairing answer")
        return ByteArray(size).also(input::readFully)
    }

    /** Each direction sends one block, so the counter in the nonce is always 0 and never repeats for a key. */
    private fun gcm(mode: Int, key: SecretKeySpec, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, key, GCMParameterSpec(128, ByteArray(12)))
        return cipher.doFinal(data)
    }

    private fun hkdf(secret: ByteArray, info: ByteArray, size: Int): ByteArray {
        fun mac(key: ByteArray, data: ByteArray) =
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }
        return mac(mac(ByteArray(32), secret), info + 1).copyOf(size)
    }
}

/** One connection to this phone's Wireless debugging. */
class AdbConnection private constructor(private val socket: SSLSocket) : Closeable {

    private class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    /** Runs one shell command and returns what it printed. */
    fun shell(command: String): String {
        write(socket.outputStream, OPEN, 1, 0, "shell:$command\u0000".toByteArray())
        val output = ByteArrayOutputStream()
        while (true) {
            val message = read(DataInputStream(socket.inputStream))
            when (message.command) {
                OKAY -> Unit
                WRTE -> {
                    output.write(message.data)
                    write(socket.outputStream, OKAY, 1, message.arg0)
                }
                CLSE -> {
                    write(socket.outputStream, CLSE, 1, message.arg0)
                    return output.toString("UTF-8")
                }
            }
            if (output.size() > MAX_DATA) throw IOException("Too much output")
        }
    }

    override fun close() = socket.close()

    companion object {
        private const val CNXN = 0x4e584e43
        private const val STLS = 0x534c5453
        private const val AUTH = 0x48545541
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRTE = 0x45545257
        private const val CLSE = 0x45534c43
        private const val PROTOCOL = 0x01000001
        private const val STLS_VERSION = 0x01000000
        private const val MAX_DATA = 256 * 1024

        fun open(identity: AdbIdentity, port: Int): AdbConnection {
            val plain = Socket()
            try {
                plain.connect(InetSocketAddress(HOST, port), CONNECT_MS)
                plain.tcpNoDelay = true
                plain.soTimeout = READ_MS
                write(plain.outputStream, CNXN, PROTOCOL, MAX_DATA, "host::\u0000".toByteArray())
                val first = read(DataInputStream(plain.inputStream))
                if (first.command != STLS) throw IOException("Not Wireless debugging (${first.command.toString(16)})")
                write(plain.outputStream, STLS, STLS_VERSION, 0)
                val socket = identity.tls().socketFactory.createSocket(plain, HOST, port, true) as SSLSocket
                val answer = try {
                    socket.startHandshake()
                    read(DataInputStream(socket.inputStream))
                } catch (e: SSLException) {
                    // In TLS 1.3 a refused client key only shows up on the first read.
                    throw NotPairedException(e)
                }
                if (answer.command == AUTH) throw NotPairedException()
                if (answer.command != CNXN) throw IOException("Unexpected answer (${answer.command.toString(16)})")
                return AdbConnection(socket)
            } catch (e: Exception) {
                runCatching { plain.close() }
                throw e
            }
        }

        private fun write(out: java.io.OutputStream, command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
            val buffer = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(command).putInt(arg0).putInt(arg1).putInt(data.size)
            buffer.putInt(data.sumOf { it.toInt() and 0xFF }).putInt(command.inv()).put(data)
            out.write(buffer.array())
            out.flush()
        }

        private fun read(input: DataInputStream): Message {
            val header = ByteBuffer.wrap(ByteArray(24).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            val command = header.int
            val arg0 = header.int
            val arg1 = header.int
            val size = header.int
            header.int
            if (header.int != command.inv() || size !in 0..MAX_DATA) throw IOException("Unexpected ADB message")
            return Message(command, arg0, arg1, ByteArray(size).also(input::readFully))
        }
    }
}
