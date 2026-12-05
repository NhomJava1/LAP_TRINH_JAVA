package com.octapoint.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CreditLotConsumptionRepository extends JpaRepository<CreditLotConsumption, String> {

    List<CreditLotConsumption> findByRedemptionTransactionId(String redemptionTransactionId);
}
