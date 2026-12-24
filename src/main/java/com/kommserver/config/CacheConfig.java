package com.kommserver.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Caching wraps transactions (a lower order is further out), so an eviction happens after the change is committed. The
 * other way round, a reader could put the old permissions back in the cache between the eviction and the commit.
 */
@Configuration
@EnableCaching(order = Ordered.LOWEST_PRECEDENCE - 1)
public class CacheConfig {
}
