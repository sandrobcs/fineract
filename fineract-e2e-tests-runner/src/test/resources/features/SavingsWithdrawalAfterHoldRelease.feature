@SavingsWithdrawalAfterHoldRelease
Feature: Savings withdrawal after releasing a selected hold

  Scenario: Reject an over-limit withdrawal, release one hold, and retry once
    When Admin sets the business date to "1 June 2022"
    And Admin creates a client with random data
    And Operator creates a USD savings account with a 100 minimum and 10 withdrawal fee on "1 June 2022"
    And Operator deposits 1000.00 and places holds of 200.00 and 100.00 on "1 June 2022"
    When Operator attempts a withdrawal of 590.01 before releasing a hold
    Then The withdrawal is rejected without changing the balance, holds, or statement
    When Operator releases the 100.00 hold by its transaction ID
    Then The 200.00 hold remains active and the balance is unchanged
    When Operator retries the 590.01 withdrawal
    Then The statement has one withdrawal and one fee, with the expected final balance and available balance
