package com.appsinnova.admin.component.shiro.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 项目-shiro会话配置项
 * @author 小懒虫
 * @date 2018/11/6
 */
@Data
@Component
@ConfigurationProperties(prefix = "project.shiro")
public class ShiroProjectProperties {
    // cookie记住登录信息时间（天），默认7天；外置可用 project.shiro.remember-me-timeout 覆盖
    private Integer rememberMeTimeout = 7;
    // Session会话超时时间（秒），默认30分钟；外置可用 project.shiro.global-session-timeout 覆盖
    private Integer globalSessionTimeout = 1800;
    // Session会话检测间隔时间（秒），默认15分钟
    private Integer sessionValidationInterval = 900;
}
