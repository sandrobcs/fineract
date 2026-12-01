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
package org.apache.fineract.integrationtests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.math.BigDecimal;
import java.util.List;
import org.apache.fineract.client.feign.util.CallFailedRuntimeException;
import org.apache.fineract.client.models.PostSavingsProductsRequest;
import org.apache.fineract.client.models.SavingsAccountTransactionData;
import org.apache.fineract.integrationtests.client.feign.FeignSavingsTestBase;
import org.apache.fineract.integrationtests.client.feign.modules.SavingsRequestBuilders;
import org.apache.fineract.integrationtests.client.feign.modules.SavingsTestData;
import org.apache.fineract.integrationtests.client.feign.modules.SavingsTestValidators;
import org.junit.jupiter.api.Test;

class SavingsWithdrawalBalanceIntegrationTest extends FeignSavingsTestBase {

    private static final String ACCOUNT_DATE = "01 March 2013";
    private static final String HOLD_REASON = "withdrawal boundary test";
    private static final String INSUFFICIENT_BALANCE_CODE = "error.msg.savingsaccount.transaction.insufficient.account.balance";

    @Test
    void withdrawalAtLimitPersistsExactlyOneWithdrawalAndOneFee() {
        final Long savingsId = createPreparedAccount();
        final Long firstHoldId = savingsTransactionHelper.holdAmount(savingsId, "200.00", ACCOUNT_DATE, HOLD_REASON).getResourceId();
        assertNotNull(firstHoldId);
        assertBalances(savingsId, "1000.00", "800.00");
        final Long secondHoldId = savingsTransactionHelper.holdAmount(savingsId, "100.00", ACCOUNT_DATE, HOLD_REASON).getResourceId();
        assertNotNull(secondHoldId);
        assertBalances(savingsId, "1000.00", "700.00");

        assertNotNull(savingsTransactionHelper.withdraw(savingsId, "590.00", ACCOUNT_DATE).getResourceId());

        final List<SavingsAccountTransactionData> transactions = savingsTransactionHelper.getTransactions(savingsId);
        final List<SavingsAccountTransactionData> withdrawals = transactions.stream()
                .filter(transaction -> transaction.getTransactionType().getCode().equals("savingsAccountTransactionType.withdrawal"))
                .toList();
        final List<SavingsAccountTransactionData> withdrawalFees = transactions.stream()
                .filter(transaction -> transaction.getTransactionType().getCode().equals("savingsAccountTransactionType.withdrawalFee"))
                .toList();
        assertThat(withdrawals).hasSize(1);
        assertThat(withdrawals.get(0).getAmount()).isEqualByComparingTo("590.00");
        assertThat(withdrawalFees).hasSize(1);
        assertThat(withdrawalFees.get(0).getAmount()).isEqualByComparingTo("10.00");
        SavingsTestValidators.verifyAmount(new BigDecimal("400.00"), savingsHelper.getSavingsSummary(savingsId).getAccountBalance(),
                "Balance after boundary withdrawal");
        SavingsTestValidators.verifyAmount(new BigDecimal("100.00"), savingsHelper.getSavingsSummary(savingsId).getAvailableBalance(),
                "Available balance with both holds still active");
    }

    @Test
    void rejectedWithdrawalLeavesAccountAndTransactionsUnchanged() {
        final Long savingsId = createPreparedAccount();
        final Long firstHoldId = savingsTransactionHelper.holdAmount(savingsId, "200.00", ACCOUNT_DATE, HOLD_REASON).getResourceId();
        assertNotNull(firstHoldId);
        assertBalances(savingsId, "1000.00", "800.00");
        final Long secondHoldId = savingsTransactionHelper.holdAmount(savingsId, "100.00", ACCOUNT_DATE, HOLD_REASON).getResourceId();
        assertNotNull(secondHoldId);
        assertBalances(savingsId, "1000.00", "700.00");

        final List<String> transactionsBefore = transactionSnapshot(savingsTransactionHelper.getTransactions(savingsId));
        final CallFailedRuntimeException error = savingsTransactionHelper.withdrawExpectingError(savingsId, "590.01", ACCOUNT_DATE);

        assertThat(error.getStatus()).isEqualTo(403);
        SavingsTestValidators.verifyFirstErrorCode(INSUFFICIENT_BALANCE_CODE, error);
        assertThat(transactionSnapshot(savingsTransactionHelper.getTransactions(savingsId))).isEqualTo(transactionsBefore);
        SavingsTestValidators.verifyAmount(new BigDecimal("1000.00"), savingsHelper.getSavingsSummary(savingsId).getAccountBalance(),
                "Balance after rejected withdrawal");
        SavingsTestValidators.verifyAmount(new BigDecimal("700.00"), savingsHelper.getSavingsSummary(savingsId).getAvailableBalance(),
                "Available balance after rejected withdrawal");
    }

    private Long createPreparedAccount() {
        final Long clientId = createClient();
        final PostSavingsProductsRequest product = SavingsRequestBuilders
                .savingsProduct(SavingsTestData.InterestCompoundingPeriodType.DAILY, SavingsTestData.InterestPostingPeriodType.MONTHLY,
                        SavingsTestData.InterestCalculationType.DAILY_BALANCE)
                .digitsAfterDecimal(2).nominalAnnualInterestRate(0.0).minRequiredBalance(new BigDecimal("100.00"))
                .enforceMinRequiredBalance(true).withdrawalFeeForTransfers(true);
        final Long productId = createSavingsProduct(product).getResourceId();
        assertNotNull(productId);
        final Long savingsId = submitSavingsApplication(clientId, productId, ACCOUNT_DATE).getSavingsId();
        assertNotNull(savingsId);

        final Long chargeId = savingsChargeHelper.createCharge(SavingsRequestBuilders.savingsWithdrawalFeeCharge().amount(10.0))
                .getResourceId();
        assertNotNull(chargeId);
        assertNotNull(savingsChargeHelper.addChargeToSavings(savingsId, chargeId, 10.0f).getResourceId());

        approveSavings(savingsId, ACCOUNT_DATE);
        activateSavings(savingsId, ACCOUNT_DATE);
        assertNotNull(savingsTransactionHelper.deposit(savingsId, "1000.00", ACCOUNT_DATE).getResourceId());
        assertBalances(savingsId, "1000.00", "1000.00");
        return savingsId;
    }

    private void assertBalances(final Long savingsId, final String balance, final String availableBalance) {
        SavingsTestValidators.verifyAmount(new BigDecimal(balance), savingsHelper.getSavingsSummary(savingsId).getAccountBalance(),
                "Savings account balance");
        SavingsTestValidators.verifyAmount(new BigDecimal(availableBalance),
                savingsHelper.getSavingsSummary(savingsId).getAvailableBalance(), "Savings account available balance");
    }

    private static List<String> transactionSnapshot(final List<SavingsAccountTransactionData> transactions) {
        return transactions.stream().map(transaction -> "%s:%s:%s".formatted(transaction.getId(),
                transaction.getTransactionType().getCode(), transaction.getAmount())).toList();
    }
}
