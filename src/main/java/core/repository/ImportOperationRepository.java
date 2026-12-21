package core.repository;

import core.model.ImportOperation;
import core.model.ImportStatus;
import core.security.CurrentUser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

@ApplicationScoped
public class ImportOperationRepository {
    @PersistenceContext(unitName = "lab1")
    EntityManager em;
    @Inject
    CurrentUser currentUser;

    public List<ImportOperation> history() {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<ImportOperation> query = cb.createQuery(ImportOperation.class);
        Root<ImportOperation> operation = query.from(ImportOperation.class);
        operation.fetch("user");
        if (!currentUser.isAdmin()) {
            query.where(cb.equal(operation.get("user").get("id"), currentUser.id()));
        }
        query.orderBy(cb.desc(operation.get("id")));
        return em.createQuery(query).getResultList();
    }

    public ImportOperation find(long id) {
        return em.find(ImportOperation.class, id);
    }

    public ImportOperation findByKey(long userId, String idempotencyKey) {
        return em.createQuery("""
                select o from ImportOperation o
                where o.user.id = :userId and o.idempotencyKey = :key
                """, ImportOperation.class)
                .setParameter("userId", userId)
                .setParameter("key", idempotencyKey)
                .setHint("jakarta.persistence.cache.retrieveMode", CacheRetrieveMode.BYPASS)
                .setHint("jakarta.persistence.cache.storeMode", CacheStoreMode.REFRESH)
                .getResultList().stream().findFirst().orElse(null);
    }

    public boolean createIfAbsent(ImportOperation operation) {
        return em.createNativeQuery("""
                insert into import_operation (user_id, status, object_key, owner_id, locked_until,
                                              idempotency_key)
                values (?1, 'IN_PROGRESS', ?2, ?3, cast(?4 as timestamptz), ?5)
                on conflict (user_id, idempotency_key) do nothing
                """)
                .setParameter(1, operation.getUser().getId())
                .setParameter(2, operation.getObjectKey())
                .setParameter(3, operation.getOwnerId())
                .setParameter(4, operation.getLockedUntil().toString())
                .setParameter(5, operation.getIdempotencyKey())
                .executeUpdate() == 1;
    }

    public ImportOperation lock(long id) {
        return em.find(ImportOperation.class, id, LockModeType.PESSIMISTIC_WRITE,
                Map.of("jakarta.persistence.cache.storeMode", CacheStoreMode.REFRESH,
                        "jakarta.persistence.cache.retrieveMode", CacheRetrieveMode.BYPASS));
    }

    public OffsetDateTime now() {
        Number millis = (Number) em.createNativeQuery(
                "select cast(extract(epoch from clock_timestamp()) * 1000 as bigint)").getSingleResult();
        return Instant.ofEpochMilli(millis.longValue()).atOffset(ZoneOffset.UTC);
    }

    public List<Long> pendingCleanup() {
        return em.createQuery("""
                select o.id from ImportOperation o
                where (o.status = :inProgress and (o.lockedUntil is null or o.lockedUntil <= :now))
                    or (o.status = :failed and o.objectKey is not null)
                order by o.id
                """, Long.class)
                .setParameter("failed", ImportStatus.FAILED)
                .setParameter("inProgress", ImportStatus.IN_PROGRESS)
                .setParameter("now", now())
                .setMaxResults(10)
                .getResultList();
    }
}
