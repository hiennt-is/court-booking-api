package com.example.courtbooking.court;

import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Dynamic WHERE clauses for court search. Each filter is optional:
 * a null argument simply adds no condition.
 */
public final class CourtSpecifications {

    private CourtSpecifications() {
        // utility class: static methods only
    }

    public static Specification<Court> filter(CourtType type, BigDecimal minPrice, BigDecimal maxPrice) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            // Always: only active (not soft-deleted) courts
            predicates.add(cb.isTrue(root.get("active")));

            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (minPrice != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("pricePerHour"), minPrice));
            }
            if (maxPrice != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("pricePerHour"), maxPrice));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
