package com.company.erp.pos.dto;

import com.company.erp.payment.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The full POS checkout payload (spec section 11).
 *
 * - branchId is only ever a target, checked against the authenticated
 *   user's actual branch access inside PosCheckoutService - never trusted
 *   as authorization on its own.
 * - discountAmount is a flat amount subtracted from the item subtotal.
 * - amountPaid may be less than the (discounted) total, in which case
 *   customerId becomes required and the remainder is tracked as credit - a
 *   Loan is created for it (Phase 7); amountPaid may also be 0 for a
 *   fully-on-credit sale.
 * - bankId is the registered bank a BANK payment went into (chosen from the POS dropdown);
 *   accountReference is then just the transfer/receipt reference the cashier typed. bankName
 *   is only for older clients that type a bank name instead of choosing one.
 * - expenses (optional): costs of this one sale (labour, delivery...), saved as Expense rows linked to the sale.
 *   They do not change the sale total or what the customer pays. Needs EXPENSE_CREATE.
 * - giveOnCredit: products given to a neighbouring store without payment ("Borrow / Give on Credit"). Needs the store as
 *   customerId, the expected repayment date as loanDueDate and amountPaid 0. It opens a STORE_CREDIT loan; the
 *   store's repayment, returns and exchanges are all settled later on the Loans page.
<<<<<<< HEAD
 * - saleDate (optional): the day the sale really happened, for sales entered later than they were made. Omitted = today.
 *   It can be today or earlier, never in the future.
 * - remark (optional): a short free-text note kept with the sale.
=======
>>>>>>> 57981317f2c2d762c546c234ee295b73e5c272aa
 * - loanDueDate only matters when a loan gets created (remainingAmount > 0);
 *   if omitted, the loan defaults to a 30-day due date. Ignored entirely
 *   when the sale is paid in full.
 */
public record CheckoutRequest(
        @NotNull UUID branchId,
        UUID customerId,
        @NotEmpty @Valid List<CheckoutItemRequest> items,
        @DecimalMin(value = "0.0", inclusive = true) BigDecimal discountAmount,
        @NotNull PaymentMethod paymentMethod,
        @NotNull @DecimalMin(value = "0.0", inclusive = true) BigDecimal amountPaid,
        String bankName,
        String accountReference,
        LocalDate loanDueDate,
        UUID bankId,
        @Valid List<CheckoutExpenseRequest> expenses,
<<<<<<< HEAD
        Boolean giveOnCredit,
        LocalDate saleDate,
        @Size(max = 500) String remark
=======
        Boolean giveOnCredit
>>>>>>> 57981317f2c2d762c546c234ee295b73e5c272aa
) {
    /** Keeps the older 10-argument form (no sale expenses) working. */
    public CheckoutRequest(UUID branchId, UUID customerId, List<CheckoutItemRequest> items, BigDecimal discountAmount,
                           PaymentMethod paymentMethod, BigDecimal amountPaid, String bankName,
                           String accountReference, LocalDate loanDueDate, UUID bankId) {
        this(branchId, customerId, items, discountAmount, paymentMethod, amountPaid, bankName,
<<<<<<< HEAD
                accountReference, loanDueDate, bankId, null, null, null, null);
=======
                accountReference, loanDueDate, bankId, null, null);
>>>>>>> 57981317f2c2d762c546c234ee295b73e5c272aa
    }

    /** The form with sale expenses but no "give on credit". */
    public CheckoutRequest(UUID branchId, UUID customerId, List<CheckoutItemRequest> items, BigDecimal discountAmount,
                           PaymentMethod paymentMethod, BigDecimal amountPaid, String bankName,
                           String accountReference, LocalDate loanDueDate, UUID bankId,
                           List<CheckoutExpenseRequest> expenses) {
        this(branchId, customerId, items, discountAmount, paymentMethod, amountPaid, bankName,
<<<<<<< HEAD
                accountReference, loanDueDate, bankId, expenses, null, null, null);
    }

    /** The form with sale expenses and "give on credit" but no sale date or remark. */
    public CheckoutRequest(UUID branchId, UUID customerId, List<CheckoutItemRequest> items, BigDecimal discountAmount,
                           PaymentMethod paymentMethod, BigDecimal amountPaid, String bankName,
                           String accountReference, LocalDate loanDueDate, UUID bankId,
                           List<CheckoutExpenseRequest> expenses, Boolean giveOnCredit) {
        this(branchId, customerId, items, discountAmount, paymentMethod, amountPaid, bankName,
                accountReference, loanDueDate, bankId, expenses, giveOnCredit, null, null);
=======
                accountReference, loanDueDate, bankId, expenses, null);
>>>>>>> 57981317f2c2d762c546c234ee295b73e5c272aa
    }

    public boolean isGiveOnCredit() {
        return Boolean.TRUE.equals(giveOnCredit);
    }
}
