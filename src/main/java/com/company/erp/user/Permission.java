package com.company.erp.user;

/**
 * Every switch that can be turned on or off for a role. The list of switches
 * is defined here, in code (each one is enforced somewhere - a page, a button
 * or a piece of information); WHICH role holds WHICH switch is data, edited
 * on the Roles & Permissions page and stored in the database
 * (see roles.AccessRole).
 *
 * group / label / description are shown on that page, so a switch added here
 * appears in the role editor automatically.
 */
public enum Permission {

    DASHBOARD_VIEW("Dashboard", "Open the Dashboard",
            "Can open the Dashboard page. What appears on it is controlled by the other Dashboard switches."),
    DASHBOARD_REVENUE("Dashboard", "Sales count and revenue",
            "The number of sales and the revenue total."),
    DASHBOARD_EXPENSES("Dashboard", "Expenses",
            "The total expenses figure and the recent expenses list."),
    DASHBOARD_LOW_STOCK("Dashboard", "Low-stock and out-of-stock alerts",
            "The low/out-of-stock counts and the alerts list."),
    DASHBOARD_RECENT_SALES("Dashboard", "Recent sales",
            "The list of recent sales."),
    DASHBOARD_RECENT_TRANSFERS("Dashboard", "Recent transfers",
            "The list of recent stock transfers."),
    DASHBOARD_BRANCH_PERFORMANCE("Dashboard", "Branch performance",
            "The table comparing branches."),
    VIEW_COSTS("Sensitive information (wherever it appears)", "Cost prices",
            "What stock cost to buy: batch cost prices and product cost columns."),
    VIEW_PROFIT("Sensitive information (wherever it appears)", "Profit figures",
            "Cost of goods sold, gross profit, net profit and profit margin."),
    VIEW_INVENTORY_VALUE("Sensitive information (wherever it appears)", "Inventory value",
            "The total money value of the stock on hand."),
    POS_ACCESS("POS", "Open the POS",
            "Can open the point-of-sale screen."),
    POS_CHOOSE_BATCH("POS", "Choose the batch to sell from",
            "Can pick a specific batch on a sale line instead of the oldest-first default."),
    POS_DISCOUNT("POS", "Apply a discount",
            "Can give a discount on a sale."),
    SALES_VIEW("Sales", "View sales history",
            "Open the Sales History page."),
    CUSTOMER_VIEW("Sales", "View customers",
            "Open the Customers page. The POS can still look customers up for people who have POS access."),
    LOAN_VIEW("Sales", "View loans",
            "Open the Loans page: sales sold on credit and what is still owed."),
    RETURN_VIEW("Sales", "View customer returns",
            "See the list of customer returns on the Returns page."),
    SALES_CREATE("Sales", "Make sales",
            "Complete sales."),
    SALES_RETURN("Sales", "Process customer returns",
            "Take back goods from a customer."),
    SALES_VOID("Sales", "Void a sale",
            "Cancel a wrong or duplicate sale entirely and reverse its stock/financial impact. Blocked once any loan payment has been recorded against it."),
    SALE_BACKDATE("Sales", "Enter sales with a past date",
            "Choose an earlier date for a sale at the POS (for a sale that was completed in the past). Without the \"Approve past-dated sales\" switch the sale waits for an admin to approve it, and the admin is told."),
    SALE_DATE_APPROVE("Sales", "Approve past-dated sales",
            "Approve or reject the sales that others entered with a past date. A past-dated sale you enter yourself is approved at once."),
    SALE_EDIT_DATE("Sales", "Change the date of a sale",
            "Edit the date of a sale in Sales History. Its payments, loan, stock movements and ledger entries move to the new date with it."),
    PRODUCT_VIEW("Inventory", "View products",
            "See the list of products (name, SKU, unit and whether it is in stock) and pick products in the POS, "
                    + "Purchases, Transfers and other forms. Does not open Batches or Stock History."),
    INVENTORY_VIEW("Inventory", "View inventory",
            "Open the Inventory page: products and stock levels."),
    BATCH_VIEW("Inventory", "View batches",
            "Open the Batches page."),
    STOCK_HISTORY_VIEW("Inventory", "View stock history",
            "Open the Stock History page."),
    INVENTORY_EDIT("Inventory", "Edit inventory",
            "Change inventory settings."),
    PRODUCT_CREATE("Inventory", "Create products",
            "Add new products."),
    PRODUCT_EDIT("Inventory", "Edit products",
            "Change product details."),
    PRODUCT_DELETE("Inventory", "Delete products",
            "Remove (hide) products."),
    WAREHOUSE_LOG("Warehouse", "Record stock received and given out",
            "Open the Warehouse page and record how many units were received and how many were given out. "
                    + "Shows quantities only - no prices, costs or customers."),
    WAREHOUSE_SETTLE("Warehouse", "Settle given-out stock into sales",
            "Turn stock the warehouse gave out into sales: choose the customer, price and payment for each part "
                    + "(a part can be paid, partly paid or on loan). Needs prices and customers, so keep it for managers."),
    STOCK_ADJUST("Inventory", "Adjust stock",
            "Manually increase or decrease stock."),
    BATCH_CREATE("Inventory", "Add batches",
            "Enter stock as a new batch without a purchase order. It is held until someone approves it."),
    BATCH_EDIT_DATE("Inventory", "Change the entry date of batches",
            "Edit the date a batch (and the stock still in it) was entered. Stock is sold oldest batch first, so this changes the order it is sold in."),
    STOCK_APPROVE("Inventory", "Approve stock changes",
            "Approve or reject stock that was added or removed by hand. Stock only moves once it is approved."),
    PURCHASE_CREATE("Purchasing", "Create purchase orders",
            "Open Purchases and raise purchase orders."),
    PURCHASE_RECEIVE("Purchasing", "Receive purchases",
            "Receive stock against a purchase order."),
    SUPPLIER_MANAGE("Purchasing", "Manage suppliers",
            "Add and edit suppliers."),
    TRANSFER_REQUEST("Transfers", "Request transfers",
            "Ask another branch for stock: create a transfer request for your branch."),
    TRANSFER_SHIP("Transfers", "Ship transfers",
            "Record the quantity your branch ships against a request. This is when the stock leaves your branch."),
    TRANSFER_RECEIVE("Transfers", "Receive transfers",
            "Record the quantity that actually arrived at your branch. This is when the stock is added."),
    TRANSFER_CONFIRM("Transfers", "Confirm received transfers",
            "As the sending branch, review what the other branch received (and any difference) and confirm it."),
    TRANSFER_ADMIN_APPROVE("Transfers", "Approve and complete transfers",
            "Give the final approval of a confirmed transfer, from any branch. The transfer is then locked."),
    TRANSFER_VIEW("Transfers", "View transfers",
            "Open Transfers and see transfers of your branch, and get told when one is completed."),
    FINANCE_VIEW("Finance", "View finance",
            "Open the Finance page: profit and loss and the list of transactions."),
    EXPENSE_VIEW("Finance", "View expenses list",
            "See the list of expenses on the Expenses page. Recording an expense is a separate switch."),
    EXPENSE_CREATE("Finance", "Record expenses",
            "Open Expenses and log an expense."),
    DEBT_VIEW("Finance", "View my credits & loans",
            "Open the My Credits & Loans page: money the business owes to banks, suppliers and others."),
    DEBT_MANAGE("Finance", "Manage my credits & loans",
            "Add, edit and record repayments on the business's own credits and loans."),
    PAYMENT_VIEW("Payments", "Open Payments",
            "Open the Payments page and see the table of payments received."),
    BANK_VIEW("Payments", "See bank accounts",
            "See the registered banks and their account numbers (the Banks tab, and the bank account on each payment)."),
    BANK_MANAGE("Payments", "Register and edit banks",
            "Register new banks and edit or deactivate existing ones."),
    DATA_IMPORT("Files", "Import files",
            "Upload an Excel file to import sales or products and stock, and download the import templates. It works together with the "
                    + "switch for what is imported (Open the POS for sales; Create products and Adjust stock for products)."),
    DATA_EXPORT("Files", "Export files",
            "Download a list or report as Excel, CSV or PDF from the Export button. Kept apart from viewing a page: a role can see a table without being able to take a copy of it."),
    REPORT_VIEW("Reports", "View reports",
            "Open the Reports page."),
    ACTIVITY_VIEW("Activity", "See notifications",
            "Open the Notifications page and the bell: sales and stock changes for the branches this role can see."),
    ACTIVITY_REVIEW("Activity", "Review activity",
            "Put a sale or stock change on hold while it is checked, and approve it once it is correct."),
    USER_MANAGE("Administration", "Manage users and roles",
            "Open Users and Roles & Permissions."),
    BRANCH_MANAGE("Administration", "Manage branches",
            "Open Branches and add or edit branches."),
    SETTINGS_MANAGE("Administration", "Open Settings",
            "Open the Settings page.");

    private final String group;
    private final String label;
    private final String description;

    Permission(String group, String label, String description) {
        this.group = group;
        this.label = label;
        this.description = description;
    }

    public String getGroup() {
        return group;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }
}
