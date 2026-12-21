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

    public void create(ImportOperation operation) {
        em.persist(operation);
        em.flush();
    }

    public ImportOperation lock(long id) {
        return em.find(ImportOperation.class, id, LockModeType.PESSIMISTIC_WRITE,
                Map.of("jakarta.persistence.cache.storeMode", CacheStoreMode.REFRESH));
    }

    public List<Long> pendingCleanup() {
        return em.createQuery("""
                select o.id from ImportOperation o
                where o.status = :inProgress
                    or (o.status = :failed and o.objectKey is not null)
                order by o.id
                """, Long.class)
                .setParameter("failed", ImportStatus.FAILED)
                .setParameter("inProgress", ImportStatus.IN_PROGRESS)
                .setMaxResults(10)
                .getResultList();
    }
}
