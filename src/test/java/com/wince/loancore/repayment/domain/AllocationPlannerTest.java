package com.wince.loancore.repayment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.wince.loancore.loan.domain.RepaymentInstallment;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * CA-REP-01 : l'ordre d'allocation (pénalités → assurance → intérêts →
 * capital, échéance la plus ancienne d'abord) est vérifié à la main, sans
 * base ni Spring.
 */
class AllocationPlannerTest {

    private static RepaymentInstallment installment(int number, String principal,
                                                    String interest, String insurance,
                                                    String penalty) {
        RepaymentInstallment i = new RepaymentInstallment();
        i.setId(UUID.randomUUID());
        i.setNumber(number);
        i.setPrincipalDue(scale(principal));
        i.setInterestDue(scale(interest));
        i.setInsuranceDue(scale(insurance));
        i.setFeeDue(scale("0"));
        i.setPenaltyDue(scale(penalty));
        i.setPrincipalPaid(scale("0"));
        i.setInterestPaid(scale("0"));
        i.setInsurancePaid(scale("0"));
        i.setPenaltyPaid(scale("0"));
        return i;
    }

    private static BigDecimal scale(String value) {
        return new BigDecimal(value).setScale(4, RoundingMode.HALF_UP);
    }

    @Test
    void caRep01PaysPenaltyThenInterestThenPrincipalAndSpillsOver() {
        RepaymentInstallment first = installment(1, "78849", "10000", "0", "500");
        RepaymentInstallment second = installment(2, "80000", "9000", "0", "0");

        AllocationPlan plan = AllocationPlanner.plan(List.of(first, second),
                new BigDecimal("100000"));

        assertThat(plan.total()).isEqualByComparingTo("100000");
        assertThat(plan.lines()).hasSize(2);
        AllocationPlan.Line line1 = plan.lines().get(0);
        assertThat(line1.penalty()).isEqualByComparingTo("500");
        assertThat(line1.interest()).isEqualByComparingTo("10000");
        assertThat(line1.principal()).isEqualByComparingTo("78849");
        // Excédent 10 651 imputé à l'échéance suivante : intérêts puis capital.
        AllocationPlan.Line line2 = plan.lines().get(1);
        assertThat(line2.interest()).isEqualByComparingTo("9000");
        assertThat(line2.principal()).isEqualByComparingTo("1651");
        assertThat(plan.penaltyTotal().add(plan.interestTotal())
                .add(plan.principalTotal())).isEqualByComparingTo("100000");
    }

    @Test
    void orderIsPenaltyInsuranceInterestPrincipal() {
        RepaymentInstallment i = installment(1, "1000", "400", "300", "200");

        AllocationPlan plan = AllocationPlanner.plan(List.of(i), new BigDecimal("650"));

        AllocationPlan.Line line = plan.lines().get(0);
        assertThat(line.penalty()).isEqualByComparingTo("200");
        assertThat(line.insurance()).isEqualByComparingTo("300");
        assertThat(line.interest()).isEqualByComparingTo("150");
        assertThat(line.principal()).isEqualByComparingTo("0");
    }

    @Test
    void fullyPaidInstallmentIsSkipped() {
        RepaymentInstallment paid = installment(1, "0", "0", "0", "0");
        RepaymentInstallment open = installment(2, "500", "0", "0", "0");

        AllocationPlan plan = AllocationPlanner.plan(List.of(paid, open), new BigDecimal("100"));

        assertThat(plan.lines()).hasSize(1);
        assertThat(plan.lines().get(0).installmentNumber()).isEqualTo(2);
    }

    @Test
    void amountLargerThanDebtIsCappedAtRemainingDue() {
        RepaymentInstallment i = installment(1, "1000", "0", "0", "0");

        AllocationPlan plan = AllocationPlanner.plan(List.of(i), new BigDecimal("5000"));

        assertThat(plan.total()).isEqualByComparingTo("1000");
    }
}
