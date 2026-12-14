package com.soloerp.erp.location.repository;

import java.util.List;

import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.location.entity.Location;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.stereotype.Repository;

@Repository
public class LocationRepository {
    private final EntityManager entities;

    LocationRepository(EntityManager entities) {
        this.entities = entities;
    }

    public List<Location> list(Search search) {
        // 이름과 PK로 순서를 고정하고 다음 페이지 확인을 위해 한 행을 더 읽는다.
        String sql = "SELECT * FROM location";
        if (search.q() != null) {
            sql += " WHERE (LOWER(name) LIKE :term ESCAPE '!' OR LOWER(code) LIKE :term ESCAPE '!')";
        }
        var query = entities.createNativeQuery(sql + " ORDER BY name, id LIMIT :limit OFFSET :offset", Location.class);
        if (search.q() != null) {
            query.setParameter("term", search.likePattern());
        }
        List<?> rows = query.setParameter("limit", search.size() + 1).setParameter("offset", search.offset()).getResultList();
        return rows.stream().map(Location.class::cast).toList();
    }

    public Location find(String code, boolean forUpdate) {
        return entities.createQuery("SELECT l FROM Location l WHERE l.code = :code", Location.class)
                .setParameter("code", code)
                .setLockMode(forUpdate ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE)
                .getSingleResultOrNull();
    }

    public void add(Location location) {
        entities.persist(location);
    }
}
