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
package org.apache.fineract.test.stepdef.saving;

import static org.apache.fineract.client.feign.util.FeignCalls.fail;
import static org.apache.fineract.client.feign.util.FeignCalls.ok;
import static org.assertj.core.api.Assertions.assertThat;

import io.cucumber.java.en.And;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.fineract.client.feign.FineractFeignClient;
import org.apache.fineract.client.feign.util.CallFailedRuntimeException;
import org.apache.fineract.client.models.ChargeCreateRequest;
import org.apache.fineract.client.models.PostSavingsAccountTransactionsRequest;
import org.apache.fineract.client.models.PostSavingsAccountsRequest;
import org.apache.fineract.client.models.PostSavingsProductsRequest;
import org.apache.fineract.client.models.SavingsAccountData;
import org.apache.fineract.client.models.SavingsAccountTransactionData;
import org.apache.fineract.test.factory.SavingsAccountRequestFactory;
import org.apache.fineract.test.factory.SavingsProductRequestFactory;
import org.apache.fineract.test.stepdef.AbstractStepDef;
import org.apache.fineract.test.support.TestContextKey;
import org.springframework.beans.factory.annotation.Autowired;

public class SavingsWithdrawalAfterHoldReleaseStepDef extends AbstractStepDef {

    private static final String ACCOUNT_ID = "savingsWithdrawal.accountId";
    private static final String PRODUCT_ID = "savingsWithdrawal.productId";
    private static final String FIRST_HOLD_ID = "savingsWithdrawal.firstHoldId";
    private static final String SECOND_HOLD_ID = "savingsWithdrawal.secondHoldId";
    private static final String INITIAL_TRANSACTIONS = "savingsWithdrawal.initialTransactions";
    private static final String TRANSACTION_DATE = "savingsWithdrawal.transactionDate";
    private static final String INSUFFICIENT_BALANCE_CODE = "error.msg.savingsaccount.transaction.insufficient.account.balance";
    private static final String WITHDRAWAL_TYPE = "savingsAccountTransactionType.withdrawal";
    private static final String WITHDRAWAL_FEE_TYPE = "savingsAccountTransactionType.withdrawalFee";
    private static final String HOLD_TYPE = "savingsAccountTransactionType.onHold";

    @Autowired
    private FineractFeignClient fineractClient;

    @And("Operator creates a USD savings account with a 100 minimum and 10 withdrawal fee on {string}")
    public void createAccountWithMinimumAndWithdrawalFee(final String accountDate) {
        final PostSavingsProductsRequest productRequest = SavingsProductRequestFactory.defaultSavingsProductRequest()
                .name("Withdrawal boundary " + UUID.randomUUID()).shortName(UUID.randomUUID().toString().substring(0, 4))
                .currencyCode("USD").digitsAfterDecimal(2).nominalAnnualInterestRate(0.0).minRequiredBalance(new BigDecimal("100.00"))
                .enforceMinRequiredBalance(true).withdrawalFeeForTransfers(true);
        final Long productId = ok(() -> fineractClient.savingsProduct().createSavingsProduct(productRequest)).getResourceId();
        testContext().set(PRODUCT_ID, productId);

        final ChargeCreateRequest chargeRequest = new ChargeCreateRequest().active(true).name("Withdrawal fee " + UUID.randomUUID())
                .currencyCode("USD").amount(10.0).chargeAppliesTo(2).chargeTimeType(5).chargeCalculationType(1).locale("en");
        final Long chargeId = ok(() -> fineractClient.charges().createCharge(chargeRequest)).getResourceId();

        final Long clientId = testContext().<org.apache.fineract.client.models.PostClientsResponse>get(
                TestContextKey.CLIENT_CREATE_RESPONSE).getClientId();
        final PostSavingsAccountsRequest accountRequest = SavingsAccountRequestFactory.defaultUSDSavingsAccountRequest().clientId(clientId)
                .productId(productId).submittedOnDate(accountDate);
        final Long savingsId = ok(() -> fineractClient.savingsAccount().submitSavingsApplication(accountRequest)).getSavingsId();
        testContext().set(ACCOUNT_ID, savingsId);

        ok(() -> fineractClient.savingsCharges().createSavingsAccountCharge(savingsId,
                new org.apache.fineract.client.models.PostSavingsAccountsSavingsAccountIdChargesRequest().chargeId(chargeId).amount(10.0f)
                        .locale("en").dateFormat(SavingsAccountRequestFactory.DATE_FORMAT)));
        ok(() -> fineractClient.savingsAccount().handleCommandsSavingsAccount(savingsId,
                SavingsAccountRequestFactory.defaultApproveRequest().approvedOnDate(accountDate), Map.of("command", "approve")));
        ok(() -> fineractClient.savingsAccount().handleCommandsSavingsAccount(savingsId,
                SavingsAccountRequestFactory.defaultActivateRequest().activatedOnDate(accountDate), Map.of("command", "activate")));
    }

    @And("Operator deposits 1000.00 and places holds of 200.00 and 100.00 on {string}")
    public void depositAndPlaceTwoHolds(final String transactionDate) {
        final Long savingsId = accountId();
        testContext().set(TRANSACTION_DATE, transactionDate);
        final PostSavingsAccountTransactionsRequest deposit = SavingsAccountRequestFactory.defaultDepositRequest()
                .transactionDate(transactionDate).transactionAmount(new BigDecimal("1000.00"));
        ok(() -> fineractClient.savingsAccountTransactions().createSavingsAccountTransaction(savingsId, deposit,
                Map.of("command", "deposit")));

        testContext().set(FIRST_HOLD_ID, placeHold(savingsId, "200.00", transactionDate));
        testContext().set(SECOND_HOLD_ID, placeHold(savingsId, "100.00", transactionDate));
        testContext().set(INITIAL_TRANSACTIONS, transactionSnapshot(readAccount(savingsId).getTransactions()));
    }

    @When("Operator attempts a withdrawal of 590.01 before releasing a hold")
    public void attemptWithdrawalBeforeRelease() {
        final CallFailedRuntimeException error = fail(() -> fineractClient.savingsAccountTransactions()
                .createSavingsAccountTransaction(accountId(), withdrawal("590.01"), "withdrawal"));
        assertThat(error.getStatus()).isEqualTo(403);
        final org.apache.fineract.client.feign.FeignException feignException = (org.apache.fineract.client.feign.FeignException) error
                .getCause();
        assertThat(org.apache.fineract.test.helper.ErrorResponse.fromFeignException(feignException).getSingleError()
                .getUserMessageGlobalisationCode()).isEqualTo(INSUFFICIENT_BALANCE_CODE);
        testContext().set("savingsWithdrawal.rejection", error);
    }

    @Then("The withdrawal is rejected without changing the balance, holds, or statement")
    public void verifyRejectedWithdrawalWasAtomic() {
        final SavingsAccountData account = readAccount(accountId());
        assertThat(account.getSummary().getAccountBalance()).isEqualByComparingTo("1000.00");
        assertThat(account.getSummary().getAvailableBalance()).isEqualByComparingTo("700.00");
        assertThat(transactionSnapshot(account.getTransactions())).isEqualTo(testContext().get(INITIAL_TRANSACTIONS));
        assertActiveHold(testContext().get(FIRST_HOLD_ID));
        assertActiveHold(testContext().get(SECOND_HOLD_ID));
    }

    @When("Operator releases the 100.00 hold by its transaction ID")
    public void releaseSelectedHold() {
        final Long holdId = testContext().get(SECOND_HOLD_ID);
        ok(() -> fineractClient.savingsAccountTransactions().adjustSavingsAccountTransaction(accountId(), holdId,
                new org.apache.fineract.client.models.PostSavingsAccountBulkReversalTransactionsRequest(), "releaseAmount"));
    }

    @Then("The 200.00 hold remains active and the balance is unchanged")
    public void verifySelectedHoldRelease() {
        final SavingsAccountData account = readAccount(accountId());
        assertThat(account.getSummary().getAccountBalance()).isEqualByComparingTo("1000.00");
        assertThat(account.getSummary().getAvailableBalance()).isEqualByComparingTo("800.00");
        assertActiveHold(testContext().get(FIRST_HOLD_ID));
        assertThat(readTransaction(testContext().get(SECOND_HOLD_ID)).getReleaseTransactionId()).isNotNull();
    }

    @When("Operator retries the 590.01 withdrawal")
    public void retryWithdrawal() {
        ok(() -> fineractClient.savingsAccountTransactions().createSavingsAccountTransaction(accountId(), withdrawal("590.01"),
                "withdrawal"));
    }

    @Then("The statement has one withdrawal and one fee, with the expected final balance and available balance")
    public void verifyFinalWithdrawalState() {
        final SavingsAccountData account = readAccount(accountId());
        final List<SavingsAccountTransactionData> transactions = account.getTransactions();
        assertThat(transactions).filteredOn(transaction -> WITHDRAWAL_TYPE.equals(transaction.getTransactionType().getCode()))
                .singleElement().satisfies(transaction -> assertThat(transaction.getAmount()).isEqualByComparingTo("590.01"));
        assertThat(transactions).filteredOn(transaction -> WITHDRAWAL_FEE_TYPE.equals(transaction.getTransactionType().getCode()))
                .singleElement().satisfies(transaction -> assertThat(transaction.getAmount()).isEqualByComparingTo("10.00"));
        assertThat(account.getSummary().getAccountBalance()).isEqualByComparingTo("399.99");
        assertThat(account.getSummary().getAvailableBalance()).isEqualByComparingTo("199.99");
        assertActiveHold(testContext().get(FIRST_HOLD_ID));
    }

    private Long placeHold(final Long savingsId, final String amount, final String transactionDate) {
        final PostSavingsAccountTransactionsRequest request = new PostSavingsAccountTransactionsRequest()
                .transactionAmount(new BigDecimal(amount)).transactionDate(transactionDate).reasonForBlock("test hold")
                .dateFormat(SavingsAccountRequestFactory.DATE_FORMAT).locale("en");
        return ok(() -> fineractClient.savingsAccountTransactions().createSavingsAccountTransaction(savingsId, request,
                Map.of("command", "holdAmount"))).getResourceId();
    }

    private PostSavingsAccountTransactionsRequest withdrawal(final String amount) {
        return SavingsAccountRequestFactory.defaultWithdrawRequest().transactionDate(testContext().get(TRANSACTION_DATE))
                .transactionAmount(new BigDecimal(amount));
    }

    private SavingsAccountData readAccount(final Long savingsId) {
        return ok(() -> fineractClient.savingsAccount().retrieveSavingsAccount(savingsId, Map.of("associations", "transactions")));
    }

    private SavingsAccountTransactionData readTransaction(final Long transactionId) {
        return ok(() -> fineractClient.savingsAccountTransactions().retrieveOneSavingsAccountTransaction(accountId(), transactionId));
    }

    private void assertActiveHold(final Long transactionId) {
        final SavingsAccountTransactionData hold = readTransaction(transactionId);
        assertThat(hold.getTransactionType().getCode()).isEqualTo(HOLD_TYPE);
        assertThat(hold.getReleaseTransactionId()).isEqualTo(0L);
    }

    private static List<String> transactionSnapshot(final List<SavingsAccountTransactionData> transactions) {
        return transactions.stream().map(transaction -> "%s:%s:%s".formatted(transaction.getId(),
                transaction.getTransactionType().getCode(), transaction.getAmount())).toList();
    }

    private Long accountId() {
        return testContext().get(ACCOUNT_ID);
    }
}
