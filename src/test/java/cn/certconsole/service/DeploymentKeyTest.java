package cn.certconsole.service;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.StringWriter;
import java.math.BigInteger;
import java.security.*;
import java.util.Date;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.*;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeploymentKeyTest {
  /** 临时生成含 SAN 的证书，不访问真实账号，配对密钥必须通过，其他同类型密钥必须拒绝。 */
  @ParameterizedTest
  @ValueSource(strings = {"EC", "RSA"})
  void matchKey(String type) throws Exception {
    var generator =
        KeyPairGenerator.getInstance(
            type, new org.bouncycastle.jce.provider.BouncyCastleProvider());
    generator.initialize(type.equals("EC") ? 256 : 2048);
    var pair = generator.generateKeyPair();
    var name = new X500Name("CN=test.example.org");
    long now = System.currentTimeMillis();
    var cert =
        new JcaX509v3CertificateBuilder(
                name,
                BigInteger.ONE,
                new Date(now - 60000),
                new Date(now + 60000),
                name,
                pair.getPublic())
            .addExtension(
                Extension.subjectAlternativeName,
                false,
                new GeneralNames(new GeneralName(GeneralName.dNSName, "test.example.org")))
            .build(
                new JcaContentSignerBuilder(type.equals("EC") ? "SHA256withECDSA" : "SHA256withRSA")
                    .build(pair.getPrivate()));
    var job = new ObjectMapper().createObjectNode();
    job.putArray("domains").add("test.example.org");
    var deployment = new Deployment(null);
    String chain = pem(cert);
    deployment.verify(job, chain, pem(pair.getPrivate()));
    deployment.verify(
        job,
        chain,
        pem(
            new org.bouncycastle.util.io.pem.PemObject(
                "PRIVATE KEY", pair.getPrivate().getEncoded())));
    String other = pem(generator.generateKeyPair().getPrivate());
    assertThrows(TaskFailure.class, () -> deployment.verify(job, chain, other));
  }

  /** 仅在内存中生成 PEM，不写入日志和磁盘。 */
  private String pem(Object value) throws Exception {
    var buffer = new StringWriter();
    try (var out = new JcaPEMWriter(buffer)) {
      out.writeObject(value);
    }
    return buffer.toString();
  }
}
