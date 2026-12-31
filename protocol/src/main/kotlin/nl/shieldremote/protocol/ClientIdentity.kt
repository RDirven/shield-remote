package nl.shieldremote.protocol

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/** Sleutel en zelfondertekend certificaat waarmee deze telefoon zich bij elke Shield bekendmaakt. */
class ClientIdentity(val privateKey: PrivateKey, val certificate: X509Certificate) {

    /** Bevat de privésleutel: alleen versleuteld opslaan. */
    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            for (part in listOf(privateKey.encoded, certificate.encoded)) {
                data.writeInt(part.size)
                data.write(part)
            }
        }
        return out.toByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): ClientIdentity {
            val data = DataInputStream(ByteArrayInputStream(bytes))
            fun part(): ByteArray {
                val size = data.readInt()
                require(size in 1..data.available()) { "Beschadigde sleutelopslag" }
                return ByteArray(size).also(data::readFully)
            }
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(part()))
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(part())) as X509Certificate
            return ClientIdentity(key, certificate)
        }

        /** Zelfde soort certificaat als androidtvremote2: RSA-2048, SHA-256, tien jaar geldig. */
        fun generate(commonName: String = "ShieldRemote"): ClientIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=$commonName")
            val now = System.currentTimeMillis()
            val builder = JcaX509v3CertificateBuilder(
                name,
                BigInteger.valueOf(1000),
                Date(now - DAY_MS), // marge voor een Shield met een iets achterlopende klok
                Date(now + 3650 * DAY_MS),
                name,
                pair.public,
            )
                .addExtension(Extension.basicConstraints, false, BasicConstraints(0))
                .addExtension(
                    Extension.subjectAlternativeName,
                    false,
                    GeneralNames(GeneralName(GeneralName.dNSName, commonName)),
                )
            val holder = builder.build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            return ClientIdentity(pair.private, JcaX509CertificateConverter().getCertificate(holder))
        }

        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
