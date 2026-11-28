package com.finsure.company.repository;

import com.finsure.company.entity.CompanyMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface CompanyMemberRepository extends JpaRepository<CompanyMember, UUID> {
}
