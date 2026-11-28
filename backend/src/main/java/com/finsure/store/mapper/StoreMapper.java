package com.finsure.store.mapper;

import com.finsure.branch.Branch;
import com.finsure.store.dto.StoreDtos.BranchDto;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.dto.StoreDtos.WarehouseDto;
import com.finsure.store.entity.Store;
import com.finsure.warehouse.Warehouse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper
public interface StoreMapper {

    @Mapping(target = "companyName", source = "companyName")
    @Mapping(target = "gstin", source = "gstin")
    @Mapping(target = "id", source = "store.id")
    @Mapping(target = "version", source = "store.version")
    @Mapping(target = "createdAt", source = "store.createdAt")
    @Mapping(target = "status", source = "store.status")
    @Mapping(target = "name", source = "store.name")
    StoreDto toDto(Store store, String companyName, String gstin);

    WarehouseDto toDto(Warehouse warehouse);

    BranchDto toDto(Branch branch);
}
