package com.company.erp.expense;

import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.common.dto.PageResponse;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.expense.dto.ExpenseRequest;
import com.company.erp.expense.dto.ExpenseResponse;
import com.company.erp.finance.FinancialReferenceType;
import com.company.erp.finance.FinancialTransactionService;
import com.company.erp.finance.FinancialTransactionType;
import com.company.erp.payment.PaymentMethod;
import com.company.erp.sales.Sale;
import com.company.erp.security.BranchAccessService;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ExpenseService {

    private final ExpenseRepository expenseRepository;
    private final BranchRepository branchRepository;
    private final UserRepository userRepository;
    private final BranchAccessService branchAccessService;
    private final FinancialTransactionService financialTransactionService;

    @Transactional
    public ExpenseResponse create(ExpenseRequest request) {
        branchAccessService.assertCanWriteToBranch(request.branchId());
        Branch branch = branchRepository.findById(request.branchId())
                .orElseThrow(() -> ResourceNotFoundException.of("Branch", request.branchId()));
        User creator = currentUserEntity();

        Expense expense = new Expense();
        expense.setBranch(branch);
        expense.setCategory(request.category());
        expense.setAmount(request.amount());
        expense.setDescription(request.description());
        expense.setExpenseDate(request.expenseDate());
        expense.setPaymentMethod(request.paymentMethod());
        expense.setReference(request.reference());
        expense.setCreatedBy(creator);
        expense = expenseRepository.save(expense);

        financialTransactionService.record(branch, FinancialTransactionType.EXPENSE, request.amount(),
                request.expenseDate(), FinancialReferenceType.EXPENSE, expense.getId());

        return ExpenseResponse.from(expense);
    }

    /**
     * An expense entered at POS checkout for one specific sale. Runs inside the checkout's transaction
     * (the caller has already checked branch access and EXPENSE_CREATE), so if the sale fails, this
     * expense is rolled back with it. The sale number is stored as the reference.
     */
    public Expense createForSale(Branch branch, Sale sale, User creator, ExpenseCategory category,
                                 BigDecimal amount, String description, PaymentMethod paymentMethod) {
        return createForSale(branch, sale, creator, category, amount, description, paymentMethod, LocalDate.now());
    }

    /** Same, for a sale entered later than it happened: the cost is booked on the sale's real day. */
    public Expense createForSale(Branch branch, Sale sale, User creator, ExpenseCategory category,
                                 BigDecimal amount, String description, PaymentMethod paymentMethod, LocalDate date) {
        Expense expense = new Expense();
        expense.setBranch(branch);
        expense.setSale(sale);
        expense.setCategory(category);
        expense.setAmount(amount);
        expense.setDescription(description);
        expense.setExpenseDate(date);
        expense.setPaymentMethod(paymentMethod);
        expense.setReference(sale.getSaleNumber());
        expense.setCreatedBy(creator);
        expense = expenseRepository.save(expense);
        financialTransactionService.record(branch, FinancialTransactionType.EXPENSE, amount,
                expense.getExpenseDate(), FinancialReferenceType.EXPENSE, expense.getId());
        return expense;
    }

    @Transactional(readOnly = true)
    public PageResponse<ExpenseResponse> search(BranchAccessService.BranchScope scope, UUID specificBranchId,
                                                 ExpenseCategory category, LocalDate from, LocalDate to,
                                                 Pageable pageable) {
        var branchIds = branchAccessService.resolveReadableBranchIds(scope, specificBranchId);
        var page = expenseRepository.search(branchIds, category, from, to, pageable).map(ExpenseResponse::from);
        return PageResponse.of(page);
    }

    @Transactional(readOnly = true)
    public ExpenseResponse get(UUID id) {
        Expense expense = expenseRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Expense", id));
        branchAccessService.resolveReadableBranchId(expense.getBranch().getId());
        return ExpenseResponse.from(expense);
    }

    private User currentUserEntity() {
        return userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();
    }
}
