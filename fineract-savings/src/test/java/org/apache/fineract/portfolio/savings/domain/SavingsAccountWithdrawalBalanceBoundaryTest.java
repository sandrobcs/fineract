/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.portfolio.savings.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.apache.fineract.infrastructure.businessdate.domain.BusinessDateType;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.organisation.monetary.domain.MonetaryCurrency;
import org.apache.fineract.organisation.monetary.domain.Money;
import org.apache.fineract.organisation.monetary.domain.MoneyHelper;
import org.apache.fineract.organisation.office.domain.Office;
import org.apache.fineract.portfolio.savings.exception.InsufficientAccountBalanceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SavingsAccountWithdrawalBalanceBoundaryTest {

    private static final MonetaryCurrency CURRENCY = new MonetaryCurrency("USD", 2, 0);
    private static final LocalDate TRANSACTION_DATE = LocalDate.of(2026, 1, 1);
    private final Office office = mock(Office.class);

    @BeforeEach
    void setUp() {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, "default", "Default", "UTC", null));
        ThreadLocalContextUtil.setBusinessDates(new HashMap<>(Map.of(BusinessDateType.BUSINESS_DATE, TRANSACTION_DATE)));
        MoneyHelper.initializeTenantRoundingMode("default", 6);
    }

    @AfterEach
    void tearDown() {
        ThreadLocalContextUtil.reset();
        MoneyHelper.clearCache();
    }

    @ParameterizedTest(name = "withdrawal {0} with a 10.00 fee leaves balance {1}")
    @CsvSource({ "589.99, 400.01", "590.00, 400.00" })
    void withdrawalBoundaryAtOrBelowAvailableAmountIsAccepted(final String withdrawalAmount, final String expectedBalance) {
        final SavingsAccount account = accountWithDepositAndHolds();
        appendWithdrawalAndFee(account, withdrawalAmount);

        validateWithdrawal(account, withdrawalAmount);

        assertThat(account.getAccountBalance()).isEqualByComparingTo(expectedBalance);
    }

    @Test
    void withdrawalOneCentAboveAvailableAmountIsRejectedWithoutValidationSideEffects() {
        final SavingsAccount account = accountWithDepositAndHolds();
        appendWithdrawalAndFee(account, "590.01");
        final int transactionCountBeforeValidation = account.getTransactions().size();

        assertThatExceptionOfType(InsufficientAccountBalanceException.class).isThrownBy(() -> validateWithdrawal(account, "590.01"));

        assertThat(account.getTransactions()).hasSize(transactionCountBeforeValidation);
    }

    @Test
    void releasingOneHoldPreservesTheOtherAndIncreasesWithdrawableBalance() {
        final SavingsAccount account = accountWithDepositAndHolds();

        assertThat(account.getWithdrawableBalance()).isEqualByComparingTo("600.00");
        account.releaseOnHoldAmount(new BigDecimal("100.00"));

        assertThat(account.getSavingsHoldAmount()).isEqualByComparingTo("200.00");
        assertThat(account.getWithdrawableBalance()).isEqualByComparingTo("700.00");
    }

    private SavingsAccount accountWithDepositAndHolds() {
        final SavingsAccount account = new SavingsAccount();
        final SavingsAccountSummary summary = new SavingsAccountSummary();
        summary.setAccountBalance(new BigDecimal("1000.00"));
        setField(account, "currency", CURRENCY);
        setField(account, "summary", summary);
        setField(account, "enforceMinRequiredBalance", true);
        setField(account, "minRequiredBalance", new BigDecimal("100.00"));
        account.addTransaction(SavingsAccountTransaction.deposit(account, office, null, TRANSACTION_DATE,
                Money.of(CURRENCY, new BigDecimal("1000.00")), null));
        account.holdAmount(new BigDecimal("200.00"));
        account.holdAmount(new BigDecimal("100.00"));
        return account;
    }

    private void appendWithdrawalAndFee(final SavingsAccount account, final String withdrawalAmount) {
        account.addTransaction(SavingsAccountTransaction.withdrawalFee(account, office, TRANSACTION_DATE,
                Money.of(CURRENCY, new BigDecimal("10.00")), "fee"));
        account.addTransaction(SavingsAccountTransaction.withdrawal(account, office, null, TRANSACTION_DATE,
                Money.of(CURRENCY, new BigDecimal(withdrawalAmount)), "withdrawal"));
        account.getSummary()
                .setAccountBalance(new BigDecimal("1000.00").subtract(new BigDecimal("10.00")).subtract(new BigDecimal(withdrawalAmount)));
    }

    private static void validateWithdrawal(final SavingsAccount account, final String withdrawalAmount) {
        account.validateAccountBalanceConstraints(new BigDecimal(withdrawalAmount), false, null, false, false, false, null);
    }

    private static void setField(final SavingsAccount account, final String fieldName, final Object value) {
        try {
            final Field field = SavingsAccount.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(account, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to initialize savings account field " + fieldName, e);
        }
    }
}
