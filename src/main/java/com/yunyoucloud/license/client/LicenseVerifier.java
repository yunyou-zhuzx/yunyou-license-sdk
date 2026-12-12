package com.yunyoucloud.license.client;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yunyoucloud.license.exception.LicenseException;
import com.yunyoucloud.license.model.LicenseDocument;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;

/**
 * 校验本地许可证及即将保存到本地的许可证响应。
 */
final class LicenseVerifier {

    /**
     * 严格解析许可证结构和签名覆盖的业务内容。
     */
    private static final ObjectMapper SIGNATURE_MAPPER = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /**
     * 签发端使用的算法标识。
     */
    private static final String ALGORITHM = "RSA-PSS-SHA256";

    /**
     * 与 Go 签发端一致的 PSS 参数，盐长度等于 SHA-256 摘要长度。
     */
    private static final PSSParameterSpec PSS_PARAMETERS =
        new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1);

    /**
     * 从部署配置指定的路径加载的签发公钥。
     */
    private final PublicKey publicKey;

    /**
     * 创建使用指定签发公钥的校验器。
     */
    LicenseVerifier(final Path publicKeyFile) {
        this.publicKey = readPublicKey(publicKeyFile);
    }

    /**
     * 检查应用运行期间缓存的许可证是否仍在有效期内。
     */
    static void checkValidity(final LicenseDocument document, final Instant now) {
        if (Objects.isNull(document.startDate()) || Objects.isNull(document.endDate())) {
            throw new LicenseException("许可证缺少生效时间或到期时间");
        }

        final Instant start = document.startDate().toInstant();
        final Instant end = document.endDate().toInstant();
        if (!end.isAfter(start)) {
            throw new LicenseException("许可证到期时间必须晚于生效时间");
        }
        if (now.isBefore(start)) {
            throw new LicenseException("许可证尚未生效");
        }
        if (!now.isBefore(end)) {
            throw new LicenseException("许可证已过期");
        }
    }

    /**
     * 验证原始 JSON 的签名，再解析文档并检查有效期。
     */
    LicenseDocument verify(final String licenseFile) throws IOException {
        final LicenseDocument document = verifySignatureAndParse(licenseFile);
        checkValidity(document, Instant.now());
        return document;
    }

    /**
     * 验证签名并解析文档，供运行中的心跳应用已生效或尚未生效的配置变更。
     */
    LicenseDocument verifySignatureAndParse(final String licenseFile) throws IOException {
        final byte[] envelopeBytes;
        try {
            // Go 的标准 Base64 解码忽略 CR 和 LF。
            envelopeBytes = Base64.getDecoder().decode(licenseFile.replace("\r", "").replace("\n", ""));
        } catch (final IllegalArgumentException exception) {
            throw new LicenseException("许可证文件的 Base64 编码无效", exception);
        }

        final JsonNode envelope = SIGNATURE_MAPPER.readTree(envelopeBytes);
        if (!(envelope instanceof ObjectNode) || !Objects.equals(ALGORITHM, envelope.path("algorithm").textValue())) {
            throw new LicenseException("许可证签名算法必须为 RSA-PSS-SHA256");
        }
        final String data = envelope.path("data").textValue();
        final String signature = envelope.path("signature").textValue();
        if (!StringUtils.hasText(data) || !StringUtils.hasText(signature)) {
            throw new LicenseException("许可证缺少 data 或 signature");
        }

        verifySignature(data, signature);
        final JsonNode parsed = SIGNATURE_MAPPER.readTree(data);
        if (!(parsed instanceof ObjectNode payload)) {
            throw new LicenseException("许可证 data 必须包含一个 JSON 对象");
        }
        if (!payload.path("start_date").isTextual() || !payload.path("end_date").isTextual()) {
            throw new LicenseException("许可证生效时间和到期时间必须为带时区偏移的 ISO 8601 字符串");
        }
        payload.set("data", payload.deepCopy());
        payload.put("signature", signature);
        return SIGNATURE_MAPPER.treeToValue(payload, LicenseDocument.class);
    }

    /**
     * 对签发端提供的原始 UTF-8 字节验签，保留其 JSON 转义和字段顺序。
     */
    private void verifySignature(final String data, final String encodedSignature) {
        try {
            final Signature verifier = Signature.getInstance("RSASSA-PSS");
            verifier.setParameter(PSS_PARAMETERS);
            verifier.initVerify(publicKey);
            verifier.update(data.getBytes(StandardCharsets.UTF_8));
            if (!verifier.verify(Base64.getDecoder().decode(encodedSignature))) {
                throw new LicenseException("许可证签名无效");
            }
        } catch (final GeneralSecurityException | IllegalArgumentException exception) {
            throw new LicenseException("许可证签名校验失败", exception);
        }
    }

    /**
     * 读取 PEM 编码的 X.509 RSA 公钥。
     */
    private static PublicKey readPublicKey(final Path publicKeyFile) {
        if (Objects.isNull(publicKeyFile)) {
            throw new LicenseException("请配置 yunyou.license.public-key-file");
        }
        try {
            final String pem = Files.readString(publicKeyFile, StandardCharsets.US_ASCII).strip();
            final String header = "-----BEGIN PUBLIC KEY-----";
            final String footer = "-----END PUBLIC KEY-----";
            if (!pem.startsWith(header) || !pem.endsWith(footer)) {
                throw new LicenseException("许可证公钥必须为 PEM 格式的 X.509 PUBLIC KEY");
            }

            final String encodedKey = pem.substring(header.length(), pem.length() - footer.length())
                .replaceAll("\\s", "");
            final X509EncodedKeySpec keySpec = new X509EncodedKeySpec(Base64.getDecoder().decode(encodedKey));
            return KeyFactory.getInstance("RSA").generatePublic(keySpec);
        } catch (final IOException | GeneralSecurityException | IllegalArgumentException exception) {
            throw new LicenseException("无法读取许可证验签公钥: " + publicKeyFile, exception);
        }
    }
}
