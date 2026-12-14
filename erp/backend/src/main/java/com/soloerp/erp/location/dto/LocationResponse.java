package com.soloerp.erp.location.dto;

import com.soloerp.erp.location.entity.Location.Type;

/** 장소 코드는 상세 조회와 다른 업무에서 사용할 공개 식별자다. */
public record LocationResponse(String id, String code, String name, Type type, boolean active) {
}
