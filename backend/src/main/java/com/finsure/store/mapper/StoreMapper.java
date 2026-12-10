package com.finsure.store.mapper;

import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.entity.Store;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface StoreMapper {

    StoreDto toDto(Store store);
}
