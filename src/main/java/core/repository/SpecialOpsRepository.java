package core.repository;

import core.model.Organization;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

@ApplicationScoped
public class SpecialOpsRepository extends BaseRepository {
    public long countFullNameGreater(String fullName) {
        return ((Number) em.createNativeQuery("select count_full_name_greater(?1, null::bigint)")
                .setParameter(1, fullName).getSingleResult()).longValue();
    }

    @SuppressWarnings("unchecked")
    public List<Organization> findNameContains(String sub) {
        return em.createNativeQuery("select * from find_name_contains(?1, null::bigint)", Organization.class)
                .setParameter(1, sub).getResultList();
    }

    @SuppressWarnings("unchecked")
    public List<Long> uniqueRatings() {
        List<Number> ratings = em.createNativeQuery("select * from unique_ratings(null::bigint)").getResultList();
        return ratings.stream().map(Number::longValue).toList();
    }

    @SuppressWarnings("unchecked")
    public List<Organization> top5ByTurnover() {
        return em.createNativeQuery("select * from top5_by_turnover(null::bigint)", Organization.class)
                .getResultList();
    }

    public double avgEmployeesTop10() {
        return ((Number) em.createNativeQuery("select avg_employees_top10(null::bigint)")
                .getSingleResult()).doubleValue();
    }
}
