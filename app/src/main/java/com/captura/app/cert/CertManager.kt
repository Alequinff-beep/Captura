package com.captura.app.cert

import android.content.Context
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/**
 * Gera e guarda a autoridade certificadora (CA) do app e emite, sob demanda,
 * um certificado para cada domínio acessado pelo Chrome.
 */
object CertManager {
    private const val DAY = 24L * 60 * 60 * 1000
    private const val ALIAS = "captura"

    private val bc = BouncyCastleProvider()
    private val random = SecureRandom()
    private val contexts = ConcurrentHashMap<String, SSLContext>()

    @Volatile private var initialized = false
    private lateinit var dir: File
    private lateinit var caCert: X509Certificate
    private lateinit var caKey: PrivateKey
    private lateinit var leafKeys: KeyPair

    @Synchronized
    fun ensureInit(context: Context) {
        if (initialized) return
        dir = File(context.filesDir, "ca").apply { mkdirs() }
        val certFile = File(dir, "ca.der")
        val keyFile = File(dir, "ca.key")
        if (certFile.exists() && keyFile.exists()) {
            try {
                caCert = parseCert(certFile.readBytes())
                caKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            } catch (e: Exception) {
                generateCa(certFile, keyFile)
            }
        } else {
            generateCa(certFile, keyFile)
        }
        // Uma única chave para todos os certificados de site: muito mais rápido no celular.
        leafKeys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, random) }.generateKeyPair()
        initialized = true
    }

    /** Cria uma CA nova (o usuário precisará instalar de novo). */
    @Synchronized
    fun regenerate(context: Context) {
        ensureInit(context)
        generateCa(File(dir, "ca.der"), File(dir, "ca.key"))
        contexts.clear()
    }

    fun caDer(): ByteArray = caCert.encoded

    fun caName(): String = caCert.subjectX500Principal.name

    /** Verifica se a nossa CA está no repositório de certificados do usuário. */
    fun isInstalledInUserStore(): Boolean = try {
        val ks = KeyStore.getInstance("AndroidCAStore")
        ks.load(null)
        val mine = caCert.encoded
        ks.aliases().toList().any { alias ->
            alias.startsWith("user:") && (ks.getCertificate(alias)?.encoded?.contentEquals(mine) == true)
        }
    } catch (e: Exception) {
        false
    }

    fun sslContextFor(host: String): SSLContext =
        contexts.computeIfAbsent(host.lowercase(Locale.ROOT)) { createContext(it) }

    private fun generateCa(certFile: File, keyFile: File) {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, random) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val tag = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now))
        val name = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.CN, "Captura CA $tag")
            .addRDN(BCStyle.O, "Captura Debug Proxy")
            .addRDN(BCStyle.OU, "Somente para depuracao")
            .build()
        val utils = JcaX509ExtensionUtils()
        val builder = JcaX509v3CertificateBuilder(
            name, BigInteger(64, random).add(BigInteger.ONE),
            Date(now - DAY), Date(now + 3650 * DAY), name, kp.public
        )
            .addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            .addExtension(
                Extension.keyUsage, true,
                KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign or KeyUsage.digitalSignature)
            )
            .addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(kp.public))
        val signer = JcaContentSignerBuilder("SHA256withRSA").setProvider(bc).build(kp.private)
        val cert = parseCert(builder.build(signer).encoded)
        certFile.writeBytes(cert.encoded)
        keyFile.writeBytes(kp.private.encoded)
        caCert = cert
        caKey = kp.private
    }

    private fun issueLeaf(host: String): X509Certificate {
        val now = System.currentTimeMillis()
        val issuer = X500Name.getInstance(caCert.subjectX500Principal.encoded)
        val cn = if (host.length > 64) host.takeLast(64) else host
        val subject = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.CN, cn)
            .addRDN(BCStyle.O, "Captura Debug Proxy")
            .build()
        val san = if (isIpLiteral(host)) GeneralName(GeneralName.iPAddress, host)
        else GeneralName(GeneralName.dNSName, host)
        val utils = JcaX509ExtensionUtils()
        val builder = JcaX509v3CertificateBuilder(
            issuer, BigInteger(64, random).add(BigInteger.ONE),
            Date(now - DAY), Date(now + 365 * DAY), subject, leafKeys.public
        )
            .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment))
            .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
            .addExtension(Extension.subjectAlternativeName, false, GeneralNames(san))
            .addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(leafKeys.public))
            .addExtension(Extension.authorityKeyIdentifier, false, utils.createAuthorityKeyIdentifier(caCert))
        val signer = JcaContentSignerBuilder("SHA256withRSA").setProvider(bc).build(caKey)
        return parseCert(builder.build(signer).encoded)
    }

    private fun createContext(host: String): SSLContext {
        val chain = arrayOf(issueLeaf(host), caCert)
        val key = leafKeys.private
        val km = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? = null
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(ALIAS)
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String = ALIAS
            override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String = ALIAS
            override fun getCertificateChain(alias: String?): Array<X509Certificate> = chain
            override fun getPrivateKey(alias: String?): PrivateKey = key
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf<KeyManager>(km), null, null) }
    }

    private fun isIpLiteral(h: String) = h.contains(':') || h.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))

    private fun parseCert(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
}
