# YunYou License SDK

适用于 Spring Boot 3.5.5 和 Java 21。SDK 由 `@EnableYunyouLicense` 启用，授权参数从 `application.yml` 或部署环境读取。

## 接入

如果使用 SDK 源码，在 SDK 项目根目录执行 `mvn install`，再在业务项目中添加依赖。

```xml
<dependency>
    <groupId>com.yunyoucloud</groupId>
    <artifactId>yunyou-license-sdk</artifactId>
    <version>1.0.0</version>
</dependency>
```

在业务项目的 Spring Boot 启动类上添加注解。

```java
import com.yunyoucloud.license.EnableYunyouLicense;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnableYunyouLicense
public class BusinessApplication {
    // 保留应用原有的 main 方法。
}
```

在业务项目的 `application.yml` 中配置稳定的设备指纹和签发公钥，并在部署环境中设置 `YUNYOU_LICENSE_AUTHORIZATION_CODE`。同一实例重启后应使用相同的 `hardware-fingerprint`，签发服务根据授权码和设备指纹识别已有激活记录。

```yaml
yunyou:
  license:
    hardware-fingerprint: stable-device-id
    authorization-code: "${YUNYOU_LICENSE_AUTHORIZATION_CODE}"
    public-key-file: /etc/myapp/license-public.pem
    # 以下配置可省略，此处列出默认值。
    mode: hybrid
    server: http://license.yunyoucloud.local:18888
    version: "1.0.0"
    license-file: license_code/LICENSE
    heartbeat-enabled: true
    heartbeat-interval-seconds: 60
```

## 运行模式

通过 `yunyou.license.mode` 选择运行模式。默认使用 `hybrid`。

| 配置值 | 启动行为 | 本地文件 | 心跳 |
| --- | --- | --- | --- |
| `offline` | 加载预先部署的许可证文件 | 必须存在且通过签名和有效期校验 | 关闭 |
| `online` | 使用授权码和设备指纹向服务端获取许可证 | 许可证仅保存在内存中 | 默认开启 |
| `hybrid` | 优先向服务端获取许可证，服务不可用时读取本地文件 | 联网获取或心跳更新成功后保存到本地 | 默认开启 |

离线部署的最小配置如下。应用启动前需要将许可证放到指定位置。

```yaml
yunyou:
  license:
    mode: offline
    license-file: /etc/myapp/LICENSE
    public-key-file: /etc/myapp/license-public.pem
```

- 启动所需的许可证无法读取、解析、激活或从服务端获取时，应用启动失败。混合模式的激活和刷新响应也须通过校验，SDK 校验成功后原样保存响应中的 `data.license_file`。混合模式遇到网络连接失败或 HTTP 5xx 时会尝试本地文件。本地文件必须通过验签和有效期校验。服务端明确拒绝授权或返回的许可证校验失败时，应用启动失败。
- 联网模式的心跳间隔默认是 60 秒。可设置 `heartbeat-enabled: false`。心跳请求失败时由下次调度继续发送。心跳返回新许可证时，SDK 验签后更新内存，混合模式也更新本地文件。
- `com.yunyoucloud.license.config.LicenseAutoConfiguration.LicenseManager` 缓存启动时获取的许可证。业务代码可以通过管理器检查功能授权。每次通过管理器读取缓存时重新检查有效期。

## 签名和有效期

三种模式均需配置 `yunyou.license.public-key-file`，指向部署方信任的签发公钥。公钥使用带 `BEGIN PUBLIC KEY` 标记的 PEM 编码 X.509 RSA 公钥。

SDK 使用授权服务的原生 `.lic` 格式。文件以标准 Base64 编码，解码后得到含 `algorithm`、`data` 和 `signature` 的 JSON 对象。`data` 是包含许可证业务字段的 JSON 字符串。SDK 使用该字符串的原始 UTF-8 字节验签。算法标识为 `RSA-PSS-SHA256`，参数为 SHA-256、MGF1-SHA256 和 32 字节盐。

`start_date` 和 `end_date` 是签名覆盖的带时区偏移的 ISO 8601 时间。SDK 按绝对时间比较，生效时刻包含在有效期内，到期时刻起即失效。签名或有效期校验失败时，SDK 拒绝该许可证。更新后请用授权服务下载的 `.lic` 替换旧 SDK 写出的 `license.json`，或修改 `license-file` 指向新文件。

联网模式调用 `POST /api/v1/activate` 获取许可证，调用 `POST /api/v1/heartbeat` 汇报许可证和设备信息。授权服务通过授权码确定产品，SDK 保留 `product-code` 配置项供已有 Java 调用方使用。

## 功能授权和日志

签发时在 `feature_config` 中设置各功能的布尔开关。例如 `{"export": true, "batch_import": false}` 允许导出，禁用批量导入。缺失的功能或值为 `false`、`null`、字符串的功能均视为未授权。

在业务入口注入 `com.yunyoucloud.license.config.LicenseAutoConfiguration.LicenseManager`，执行业务操作前调用 `licenseManager.requireFeature("batch_import")`。未授权时会抛出 `LicenseException`，由业务项目决定如何返回错误。也可以调用 `hasFeature("batch_import")` 获取布尔结果，用于控制界面显示。

SDK 在许可证加载或更新成功后记录生效时间和到期时间。启动加载和心跳错误会记录具体原因，例如许可证过期、文件缺失、JSON 格式错误或授权服务的 HTTP 状态码。

## 接口到期拦截

Spring MVC 应用加上 `@EnableYunyouLicense` 后，会在处理每个已映射的请求前检查许可证有效期。应用运行期间许可证到期后，后续请求统一返回 HTTP 403，响应如下。

```json
{"code":"LICENSE_INVALID","message":"许可证无效或已到期"}
```

许可证在应用启动时已到期的情况下，应用启动失败。具体功能的授权仍由业务入口调用 `requireFeature()` 检查。

页面撤销某条许可证后，服务端会拒绝同一授权码、同一设备指纹重新激活该记录。在线和混合模式启用心跳时，SDK 收到服务端明确的撤销错误码后，后续 Spring MVC 请求返回 HTTP 403，错误码为 `LICENSE_REVOKED`。混合模式启动时优先走在线激活流程，服务端明确告知已撤销则启动失败。此流程独立于定时心跳开关。网络不可用时，混合模式可以用仍有效的本地许可证启动。纯离线部署无法感知服务端撤销，关闭定时心跳时混合模式只在启动时同步。

在线和混合模式开启心跳时，页面修改有效期后，SDK 会在下一次成功心跳应用新许可证，并打印 `证书授权变更` 日志，记录变更前后的生效时间和到期时间。新时间区间已到期或尚未开始时，后端接口返回 HTTP 403。混合模式会同时更新本地文件。离线模式需要重新部署许可证文件并重启应用。
