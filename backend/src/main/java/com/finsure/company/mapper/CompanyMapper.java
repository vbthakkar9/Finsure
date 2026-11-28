package com.finsure.company.mapper;

import com.finsure.company.dto.CompanyDtos.CompanyDto;
import com.finsure.company.dto.CompanyDtos.GstRegistrationDto;
import com.finsure.company.entity.Company;
import com.finsure.company.entity.CompanyGstRegistration;
import org.mapstruct.Mapper;

@Mapper
public interface CompanyMapper {

    CompanyDto toDto(Company company);

    GstRegistrationDto toDto(CompanyGstRegistration registration);
}
