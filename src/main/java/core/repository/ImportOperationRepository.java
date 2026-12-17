package core.repository;

import core.model.ImportOperation;
import core.model.ImportStatus;
import core.security.CurrentUser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    public void create(ImportOperation operation, byte[] body) {
        em.persist(operation);
        em.flush();
        em.createNativeQuery("insert into import_input (import_id, body) values (?1, ?2)")
                .setParameter(1, operation.getId())
                .setParameter(2, body == null ? new byte[0] : body)
                .executeUpdate();
    }

    public byte[] findInput(long id) {
        List<?> rows = em.createNativeQuery("select body from import_input where import_id = ?1")
                .setParameter(1, id)
                .getResultList();
        return rows.isEmpty() ? null : (byte[]) rows.get(0);
    }

    public Set<Long> failedInputIds() {
        String sql = """
                select o.id from import_operation o join import_input i on i.import_id = o.id
                where o.status = 'FAILED'
                """;
        boolean admin = currentUser.isAdmin();
        var query = em.createNativeQuery(admin ? sql : sql + " and o.user_id = ?1");
        if (!admin) {
            query.setParameter(1, currentUser.id());
        }
        Set<Long> ids = new HashSet<>();
        for (Object id : query.getResultList()) {
            ids.add(((Number) id).longValue());
        }
        return ids;
    }

    public void removeInput(long id) {
        em.createNativeQuery("delete from import_input where import_id = ?1")
                .setParameter(1, id)
                .executeUpdate();
    }

    public ImportOperation lock(long id) {
        return em.find(ImportOperation.class, id, LockModeType.PESSIMISTIC_WRITE,
                Map.of("jakarta.persistence.cache.storeMode", CacheStoreMode.REFRESH));
    }

    public List<Long> pendingCleanup(OffsetDateTime cutoff) {
        return em.createQuery("""
                select o.id from ImportOperation o
                where o.objectKey is not null and o.startedAt < :cutoff
                    and o.status in (:failed, :inProgress)
                order by o.id
                """, Long.class)
                .setParameter("failed", ImportStatus.FAILED)
                .setParameter("inProgress", ImportStatus.IN_PROGRESS)
                .setParameter("cutoff", cutoff)
                .setMaxResults(10)
                .getResultList();
    }
}
