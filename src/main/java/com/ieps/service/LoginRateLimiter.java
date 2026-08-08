package com.ieps.service;

import com.ieps.config.IepsRateLimitProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.UUID;

/**
 * 登录滑动窗口限流器（基于 Redis ZSET + Lua）
 *
 * <p><b>原理：</b></p>
 * <ul>
 *   <li>以「IP + 账号」为 key，在 Redis 中维护一个 ZSET，成员为请求时间戳</li>
 *   <li>ZSET 按分数（时间）有序，天然形成时间序列</li>
 *   <li>每次请求：先清除窗口外的旧记录（ZREMRANGEBYSCORE），再统计窗口内次数（ZCARD）</li>
 *   <li>超过阈值则拒绝，未超过则写入本次时间戳（ZADD）</li>
 * </ul>
 *
 * <p><b>为什么用 Lua：</b>"清理 + 统计 + 写入"三条命令在并发下会产生竞态
 * （检查时未超限、写入时已超限），Lua 脚本保证整段逻辑原子执行。</p>
 */
@Service
public class LoginRateLimiter {

    private static final String KEY_PREFIX = "ieps:login:limit:";

    /**
     * 滑动窗口限流 Lua 脚本
     * KEYS[1] = key；ARGV[1] = 当前时间戳；ARGV[2] = 窗口毫秒数；ARGV[3] = 最大次数；ARGV[4] = 本次成员
     * 返回 1 = 超限拒绝，0 = 允许
     */
    private static final String LIMIT_SCRIPT =
            "local key = KEYS[1]\n" +
            "local now = tonumber(ARGV[1])\n" +
            "local window = tonumber(ARGV[2])\n" +
            "local max = tonumber(ARGV[3])\n" +
            "local member = ARGV[4]\n" +
            "redis.call('ZREMRANGEBYSCORE', key, 0, now - window)\n" +
            "local count = redis.call('ZCARD', key)\n" +
            "if count >= max then\n" +
            "    return 1\n" +
            "end\n" +
            "redis.call('ZADD', key, now, member)\n" +
            "redis.call('EXPIRE', key, window / 1000 * 2)\n" +
            "return 0";

    private final DefaultRedisScript<Long> limitScript;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private IepsRateLimitProperties properties;

    public LoginRateLimiter() {
        this.limitScript = new DefaultRedisScript<>(LIMIT_SCRIPT, Long.class);
    }

    /**
     * 检查请求是否被允许
     *
     * @param userNum 登录账号（与 IP 组合成维度）
     * @return true 允许，false 触发限流
     */
    public boolean isAllowed(String clientIp, String userNum) {
        String key = KEY_PREFIX + clientIp + ":" + userNum;
        long now = System.currentTimeMillis();
        String member = now + ":" + UUID.randomUUID().toString().substring(0, 8);

        Long result = stringRedisTemplate.execute(limitScript,
                Collections.singletonList(key),
                String.valueOf(now),
                String.valueOf(properties.getWindowSeconds() * 1000),
                String.valueOf(properties.getMaxAttempts()),
                member);

        return result == null || result == 0L;
    }

    /**
     * 登录成功后清除该维度的失败记录
     */
    public void clear(String clientIp, String userNum) {
        stringRedisTemplate.delete(KEY_PREFIX + clientIp + ":" + userNum);
    }
}
