package com.yunyoucloud.license.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunyoucloud.license.config.LicenseMode;
import com.yunyoucloud.license.config.LicenseProperties;
import com.yunyoucloud.license.exception.LicenseException;
import com.yunyoucloud.license.exception.LicenseRevokedException;
import com.yunyoucloud.license.model.LicenseDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 调用许可证服务并读写本地许可证文件。
 */
public class LicenseClient {

    /**
     * 记录许可证加载和更新结果。
     */
    private static final Logger LOGGER = LoggerFactory.getLogger(LicenseClient.class);

    /**
     * 授权服务返回的许可证撤销错误码。
     */
    private static final String REVOKED_CODE = "300007";

    /**
     * 旧版授权服务要求客户端提供早于当前授权版本的时间戳，才能返回许可证。
     */
    private static final String FULL_SYNC_VERSION = Instant.EPOCH.toString();

    /**
     * 联网模式使用的 HTTP 客户端，离线模式下为空。
     */
    private final RestClient restClient;

    /**
     * 创建客户端时选定的运行模式。
     */
    private final LicenseMode mode;

    /**
     * 许可证 SDK 配置。
     */
    private final LicenseProperties properties;

    /**
     * 校验服务端签发的许可证。
     */
    private final LicenseVerifier licenseVerifier;

    /**
     * 用于解析服务端接口响应。
     */
    private final ObjectMapper objectMapper;

    /**
     * 最近验证通过的许可证，供心跳和业务查询使用。
     */
    private volatile LicenseDocument current;

    /**
     * 当前进程已收到授权服务确认的撤销状态。
     */
    private volatile boolean revoked;

    /**
     * 混合模式下本地文件尚未保存，下一次心跳继续请求相同版本。
     */
    private boolean pendingLocalSave;

    /**
     * 根据 SDK 配置创建许可证客户端。
     */
    public LicenseClient(
        final RestClient.Builder restClientBuilder,
        final LicenseProperties properties,
        final ObjectMapper objectMapper
    ) {
        this.mode = properties.getMode();
        this.restClient = mode == LicenseMode.OFFLINE
            ? null
            : restClientBuilder.baseUrl(properties.getServer()).build();
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.licenseVerifier = new LicenseVerifier(properties.getPublicKeyFile());
    }

    /**
     * 使用授权码激活许可证，混合模式下写入本地文件。
     */
    public synchronized LicenseDocument activate() {
        checkNotRevoked();
        requireOnlineAccess();
        final JsonNode response = request("/api/v1/activate", Map.of(
            "authorization_code", requireConfigured(properties.getAuthorizationCode(), "authorization-code"),
            "hardware_fingerprint", requireConfigured(properties.getHardwareFingerprint(), "hardware-fingerprint"),
            "software_version", requireConfigured(properties.getVersion(), "version")
        ));
        return acceptRemoteLicense(response.path("license_file").textValue(), false);
    }

    /**
     * 按运行模式获取许可证，混合模式在授权服务不可用时使用本地文件。
     */
    public synchronized LicenseDocument validate() {
        checkNotRevoked();
        if (mode == LicenseMode.ONLINE) {
            return refresh();
        }
        if (mode == LicenseMode.HYBRID) {
            return loadOrActivate();
        }
        return loadLocalLicense();
    }

    /**
     * 读取本地文件并校验签名及有效期。
     */
    private LicenseDocument loadLocalLicense() {

        final Path licenseFile = properties.getLicenseFile();
        try {
            return readLicenseFile(licenseFile);
        } catch (final IOException exception) {
            throw new LicenseException("读取许可证失败: " + licenseFile, exception);
        }
    }

    /**
     * 通过服务端激活接口重新获取当前设备的许可证。
     */
    public LicenseDocument refresh() {
        return activate();
    }

    /**
     * 发送设备心跳，并接收服务端提供的已签名许可证更新。
     */
    public synchronized void heartbeat() {
        if (mode == LicenseMode.OFFLINE || revoked || Objects.isNull(current)) {
            return;
        }

        final LicenseDocument document = current;
        final Map<String, String> requestBody = new HashMap<>(4);
        requestBody.put("license_key", requiredLicenseField(document.data().get("license_key"), "license_key"));
        final String fingerprint = requiredLicenseField(document.hardwareFingerprint(), "hardware_fingerprint");
        requestBody.put("hardware_fingerprint", fingerprint);
        requestBody.put("software_version", requireConfigured(properties.getVersion(), "version"));
        if (!pendingLocalSave
            && document.data().get("authorization_updated_at") instanceof String configUpdatedAt) {
            requestBody.put("config_updated_at", configUpdatedAt);
        } else {
            requestBody.put("config_updated_at", FULL_SYNC_VERSION);
        }

        final JsonNode response = request("/api/v1/heartbeat", requestBody);
        final String updatedLicense = response.path("license_file").textValue();
        if (StringUtils.hasText(updatedLicense)) {
            acceptRemoteLicense(updatedLicense, true);
        } else if (response.path("config_updated").asBoolean()) {
            throw new LicenseException("心跳报告许可证已更新，但响应缺少 license_file");
        }
    }

    /**
     * 优先获取服务端许可证，授权服务不可用时读取有效的本地许可证。
     */
    public synchronized LicenseDocument loadOrActivate() {
        if (mode == LicenseMode.OFFLINE) {
            return validate();
        }
        try {
            return activate();
        } catch (final LicenseException exception) {
            if (mode != LicenseMode.HYBRID) {
                throw exception;
            }
            final Throwable cause = exception.getCause();
            if (cause instanceof RestClientResponseException response && response.getStatusCode().is5xxServerError()) {
                LOGGER.warn("授权服务不可用，HTTP {}，尝试读取本地许可证", response.getStatusCode().value());
            } else if (cause instanceof ResourceAccessException) {
                LOGGER.warn("无法连接授权服务，尝试读取本地许可证");
            } else {
                throw exception;
            }
            try {
                return loadLocalLicense();
            } catch (final LicenseException localFailure) {
                localFailure.addSuppressed(exception);
                throw localFailure;
            }
        }
    }

    /**
     * 获取最近验证通过的许可证，并检查是否已失效。
     */
    public LicenseDocument currentLicense() {
        checkNotRevoked();
        final LicenseDocument document = current;
        if (Objects.nonNull(document)) {
            LicenseVerifier.checkValidity(document, Instant.now());
        }
        return document;
    }

    /**
     * 防止已确认撤销后继续使用或重新加载缓存。
     */
    private void checkNotRevoked() {
        if (revoked) {
            throw new LicenseRevokedException();
        }
    }

    /**
     * 读取并校验本地许可证文档。
     */
    private LicenseDocument readLicenseFile(final Path licenseFile) throws IOException {
        final LicenseDocument document = licenseVerifier.verify(Files.readString(licenseFile));
        return cacheLicense(document, "本地文件");
    }

    /**
     * 读取联网请求所需的必填配置值。
     */
    private String requireConfigured(final String value, final String propertyName) {
        if (!StringUtils.hasText(value)) {
            throw new LicenseException("请配置 yunyou.license." + propertyName);
        }
        return value;
    }

    /**
     * 检查当前客户端是否允许联网申请或刷新许可证。
     */
    private void requireOnlineAccess() {
        if (mode == LicenseMode.OFFLINE) {
            throw new LicenseException("离线模式下无法激活或刷新许可证，请配置本地许可证文件");
        }
    }

    /**
     * 读取心跳所需的许可证字段。
     */
    private String requiredLicenseField(final Object value, final String fieldName) {
        if (value instanceof String text && StringUtils.hasText(text)) {
            return text;
        }
        throw new LicenseException("许可证缺少字段 " + fieldName);
    }

    /**
     * 调用授权服务并提取成功响应中的 data 对象。
     */
    private JsonNode request(final String path, final Map<String, String> requestBody) {
        try {
            final String body = restClient.post().uri(path).body(requestBody).retrieve().body(String.class);
            if (!StringUtils.hasText(body)) {
                throw new LicenseException("许可证服务返回空响应: " + path);
            }
            final JsonNode response = objectMapper.readTree(body);
            rejectIfRevoked(response);
            final JsonNode data = response.path("data");
            if (!Objects.equals("000000", response.path("code").textValue()) || !data.isObject()) {
                throw new LicenseException("许可证服务返回无效响应: " + path);
            }
            return data;
        } catch (final RestClientResponseException exception) {
            try {
                rejectIfRevoked(objectMapper.readTree(exception.getResponseBodyAsByteArray()));
            } catch (final IOException parseException) {
                exception.addSuppressed(parseException);
            }
            throw new LicenseException("许可证服务调用失败: " + path, exception);
        } catch (final IOException | RestClientException exception) {
            throw new LicenseException("许可证服务调用失败: " + path, exception);
        }
    }

    /**
     * 仅在服务端返回明确的撤销错误码时，停用当前许可证。
     */
    private void rejectIfRevoked(final JsonNode response) {
        if (Objects.nonNull(response) && Objects.equals(REVOKED_CODE, response.path("code").textValue())) {
            revoked = true;
            throw new LicenseRevokedException();
        }
    }

    /**
     * 验证服务端返回的许可证，混合模式保存后再更新内存缓存。
     */
    private LicenseDocument acceptRemoteLicense(final String licenseFile, final boolean heartbeatUpdate) {
        if (!StringUtils.hasText(licenseFile)) {
            throw new LicenseException("许可证服务响应缺少 license_file");
        }
        try {
            final LicenseDocument document = heartbeatUpdate
                ? licenseVerifier.verifySignatureAndParse(licenseFile)
                : licenseVerifier.verify(licenseFile);
            final LicenseDocument previous = current;
            if (heartbeatUpdate && !pendingLocalSave && hasSameLegacyAuthorization(previous, document)) {
                return previous;
            }
            if (heartbeatUpdate) {
                // 即使本地保存失败，也先按服务端已签名的新有效期处理请求。
                current = document;
                logValidityChange(previous, document);
            }
            if (mode == LicenseMode.HYBRID) {
                pendingLocalSave = true;
                saveLicenseFile(licenseFile);
                pendingLocalSave = false;
            }
            return heartbeatUpdate ? document : cacheLicense(document, "授权服务");
        } catch (final IOException exception) {
            throw new LicenseException("无法读取或保存服务端签发的许可证", exception);
        }
    }

    /**
     * 旧版服务每次补同步都会重新签发，忽略仅由签发产生的时间字段。
     */
    private boolean hasSameLegacyAuthorization(final LicenseDocument previous, final LicenseDocument updated) {
        if (Objects.isNull(previous) || Objects.nonNull(updated.data().get("authorization_updated_at"))) {
            return false;
        }
        final Map<String, Object> previousData = new HashMap<>(previous.data());
        final Map<String, Object> updatedData = new HashMap<>(updated.data());
        previousData.remove("generated_at");
        updatedData.remove("generated_at");
        previousData.remove("config_updated_at");
        updatedData.remove("config_updated_at");
        return Objects.equals(previousData, updatedData);
    }

    /**
     * 记录心跳应用的有效期变更。
     */
    private void logValidityChange(final LicenseDocument previous, final LicenseDocument updated) {
        if (!previous.startDate().isEqual(updated.startDate()) || !previous.endDate().isEqual(updated.endDate())) {
            LOGGER.info(
                "证书授权变更，原生效时间={}，原到期时间={}，新生效时间={}，新到期时间={}",
                previous.startDate(), previous.endDate(), updated.startDate(), updated.endDate()
            );
        }
    }

    /**
     * 更新内存缓存并记录许可证有效期。
     */
    private LicenseDocument cacheLicense(final LicenseDocument document, final String source) {
        current = document;
        LOGGER.info(
            "许可证加载成功，模式={}，来源={}，生效时间={}，到期时间={}",
            mode, source, document.startDate(), document.endDate()
        );
        return document;
    }

    /**
     * 将签发端返回的原始许可证写入同目录临时文件，再替换本地缓存。
     */
    private void saveLicenseFile(final String licenseFile) throws IOException {
        final Path target = properties.getLicenseFile().toAbsolutePath();
        final Path directory = Files.createDirectories(target.getParent());
        final Path temporary = Files.createTempFile(directory, "license-", ".tmp");
        try {
            Files.writeString(temporary, licenseFile);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (final AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        LOGGER.info("本地许可证文件保存成功，路径={}", target);
    }
}
