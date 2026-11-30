package com.example.timetoeat.domain.merchant.repository;

import com.example.timetoeat.domain.merchant.entity.Merchant;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MerchantRepository extends JpaRepository<Merchant, Long> {
}
