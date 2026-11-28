package com.finsure.store.repository;

import com.finsure.store.entity.StoreMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface StoreMemberRepository extends JpaRepository<StoreMember, UUID> {
}
