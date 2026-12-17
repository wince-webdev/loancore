package com.wince.loancore.admin.infrastructure;

import com.wince.loancore.admin.domain.SystemParam;
import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Accès aux paramètres système (§7.1). */
@Repository
public interface SystemParamRepository extends JpaRepository<SystemParam, String> {

    /** Valeur décimale d'un paramètre numérique (ex. plafond d'usure), si présent. */
    default Optional<BigDecimal> decimalValue(String key) {
        return findById(key).map(p -> new BigDecimal(p.getValue()));
    }
}
