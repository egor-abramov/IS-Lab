package core.cache;

import org.eclipse.persistence.config.CacheIsolationType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.HardCacheWeakIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.infinispan.configuration.cache.ConfigurationBuilder;
import org.infinispan.manager.DefaultCacheManager;

import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;

public class InfinispanIdentityMap extends HardCacheWeakIdentityMap {
    private static final String MANAGER_PROPERTY = InfinispanIdentityMap.class.getName();
    private static final LongAdder HITS = new LongAdder();
    private static final LongAdder MISSES = new LongAdder();

    public InfinispanIdentityMap(int size, ClassDescriptor descriptor, AbstractSession session, boolean isolated) {
        super(size, descriptor, session, isolated);
        var manager = (DefaultCacheManager) session.getProperty(MANAGER_PROPERTY);
        String cacheName = descriptor.getJavaClassName() + "-" + UUID.randomUUID();
        var config = new ConfigurationBuilder().build();
        setCacheKeys(manager.<Object, CacheKey>createCache(cacheName, config));
    }

    @Override
    public CacheKey getCacheKey(Object primaryKey, boolean forMerge) {
        CacheKey key = super.getCacheKey(primaryKey, forMerge);
        if (!forMerge) {
            if (key == null || key.getObject() == null || descriptor.getCacheInvalidationPolicy().isInvalidated(key)) {
                MISSES.increment();
            } else {
                HITS.increment();
            }
        }
        return key;
    }

    static long hits() {
        return HITS.sum();
    }

    static long misses() {
        return MISSES.sum();
    }

    public static class Setup implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            for (ClassDescriptor descriptor : session.getDescriptors().values()) {
                var policy = descriptor.getCachePolicy();
                policy.setCacheIsolation(CacheIsolationType.SHARED);
                policy.setIdentityMapClass(InfinispanIdentityMap.class);
                policy.setIdentityMapSize(128);
            }

            session.getEventManager().addListener(new SessionEventAdapter() {
                @Override
                public void preLogin(SessionEvent event) {
                    session.setProperty(MANAGER_PROPERTY, new DefaultCacheManager());
                }

                @Override
                public void postLogout(SessionEvent event) {
                    var manager = (DefaultCacheManager) session.getProperty(MANAGER_PROPERTY);
                    if (manager != null) {
                        manager.stop();
                    }
                }
            });
        }
    }
}
