package core.cache;

import jakarta.annotation.Priority;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;

@LogL2Cache
@Interceptor
@Priority(Interceptor.Priority.APPLICATION)
public class L2CacheLogInterceptor {
    private static final System.Logger LOG = System.getLogger(L2CacheLogInterceptor.class.getName());

    @AroundInvoke
    public Object logCacheStats(InvocationContext context) throws Exception {
        try {
            return context.proceed();
        } finally {
            if (Boolean.getBoolean("lab1.cache.log")) {
                LOG.log(System.Logger.Level.INFO, "JPA L2 cache hits={0}, misses={1}",
                        InfinispanIdentityMap.hits(), InfinispanIdentityMap.misses());
            }
        }
    }
}
