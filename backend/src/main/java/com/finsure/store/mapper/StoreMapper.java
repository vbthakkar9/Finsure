package com.finsure.store.mapper;

import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.entity.Store;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface StoreMapper {

    @Mapping(target = "gstin", source = "gstin")
    @Mapping(target = "id", source = "store.id")
    @Mapping(target = "version", source = "store.version")
    @Mapping(target = "createdAt", source = "store.createdAt")
    @Mapping(target = "status", source = "store.status")
    @Mapping(target = "name", source = "store.name")
    StoreDto toDto(Store store, String gstin);
}
