package com.ieps.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 登录限流配置
 */
@Component
@ConfigurationProperties(prefix = "ieps.login-rate-limit")
public class IepsRateLimitProperties {

    private long windowSeconds = 60;
    private long maxAttempts = 5;

    public long getWindowSeconds() {
        return windowSeconds;
    }

    public void setWindowSeconds(long windowSeconds) {
        this.windowSeconds = windowSeconds;
    }

    public long getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(long maxAttempts) {
        this.maxAttempts = maxAttempts;
    }
}
