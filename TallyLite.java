import java.io.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * @author Lone_Wolf
 * TallyLite — a minimal console-based double-entry accounting system in Java.
 * Features:
 *  - Create Ledgers (Accounts) under groups: ASSET, LIABILITY, EQUITY, INCOME, EXPENSE, CASH, BANK
 *  - Record Vouchers (Journal, Payment, Receipt, Contra, Sales, Purchase)
 *  - Day Book (vouchers by date range)
 *  - Ledger Statement with running balance
 *  - Trial Balance
 *  - Profit & Loss
 *  - Balance Sheet
 *  - Save / Load data to a single .dat file (Java serialization)
 *
 * NOTE: This is an educational replica inspired by Tally — not affiliated with Tally Solutions.
 */

public class TallyLite implements Serializable {
    // ===== Domain Types =====
    public enum AccountType { ASSET, LIABILITY, EQUITY, INCOME, EXPENSE, CASH, BANK }

    public static class Account implements Serializable {
        public final String name;
        public final AccountType type;
        public Account(String name, AccountType type) { this.name = name; this.type = type; }
        @Override public String toString() { return name + " (" + type + ")"; }
    }

    public static class Entry implements Serializable {
        public final String accountName;
        public final BigDecimal debit;   // >= 0
        public final BigDecimal credit;  // >= 0
        public Entry(String accountName, BigDecimal debit, BigDecimal credit) {
            this.accountName = accountName;
            this.debit = debit.setScale(2, RoundingMode.HALF_UP);
            this.credit = credit.setScale(2, RoundingMode.HALF_UP);
        }
    }

    public enum VoucherType { JOURNAL, PAYMENT, RECEIPT, CONTRA, SALES, PURCHASE }

    public static class Voucher implements Serializable {
        public final String id; // e.g., VCH-0001
        public final LocalDate date;
        public final VoucherType type;
        public final String narration;
        public final List<Entry> entries; // must balance
        public Voucher(String id, LocalDate date, VoucherType type, String narration, List<Entry> entries) {
            this.id = id; this.date = date; this.type = type; this.narration = narration; this.entries = entries;
        }
        public BigDecimal totalDebit() { return entries.stream().map(e -> e.debit).reduce(BigDecimal.ZERO, BigDecimal::add); }
        public BigDecimal totalCredit() { return entries.stream().map(e -> e.credit).reduce(BigDecimal.ZERO, BigDecimal::add); }
    }

    // ===== Books =====
    private final Map<String, Account> accounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final List<Voucher> vouchers = new ArrayList<>();
    private int voucherSeq = 1;

    // ===== Account Ops =====
    public void addAccount(String name, AccountType type) {
        if (accounts.containsKey(name)) throw new IllegalArgumentException("Account already exists: " + name);
        accounts.put(name, new Account(name, type));
    }

    // ===== Voucher Ops =====
    public Voucher addVoucher(LocalDate date, VoucherType type, String narration, List<Entry> entries) {
        BigDecimal dr = entries.stream().map(e -> e.debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal cr = entries.stream().map(e -> e.credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (dr.compareTo(cr) != 0) throw new IllegalArgumentException("Voucher not balanced. DR=" + dr + ", CR=" + cr);
        for (Entry e : entries) if (!accounts.containsKey(e.accountName)) throw new IllegalArgumentException("Missing account: " + e.accountName);
        String id = String.format("VCH-%05d", voucherSeq++);
        Voucher v = new Voucher(id, date, type, narration, entries);
        vouchers.add(v);
        vouchers.sort(Comparator.comparing((Voucher x) -> x.date).thenComparing(x -> x.id));
        return v;
    }

    // ===== Reporting Helpers =====
    private static int signFor(AccountType type) {
        // Debit-positive types: ASSET, EXPENSE, CASH, BANK
        // Credit-positive types: LIABILITY, EQUITY, INCOME
        return switch (type) {
            case ASSET, EXPENSE, CASH, BANK -> +1;
            case LIABILITY, EQUITY, INCOME -> -1;
        };
    }

    private Map<String, BigDecimal> computeClosingBalances(LocalDate toDateInclusive) {
        Map<String, BigDecimal> bal = new HashMap<>();
        for (Account a : accounts.values()) bal.put(a.name, BigDecimal.ZERO.setScale(2));
        for (Voucher v : vouchers) {
            if (!v.date.isAfter(toDateInclusive)) {
                for (Entry e : v.entries) {
                    Account a = accounts.get(e.accountName);
                    BigDecimal delta = e.debit.subtract(e.credit).multiply(BigDecimal.valueOf(signFor(a.type)));
                    bal.put(a.name, bal.get(a.name).add(delta));
                }
            }
        }
        return bal; // Positive means natural sign per account type
    }

    // ===== Reports =====
    public void trialBalance(LocalDate toDate, PrintStream out) {
        Map<String, BigDecimal> bal = computeClosingBalances(toDate);
        out.println("\n=== Trial Balance as on " + toDate + " ===");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
        for (Account a : accounts.values()) {
            BigDecimal amt = bal.getOrDefault(a.name, BigDecimal.ZERO);
            if (amt.compareTo(BigDecimal.ZERO) > 0) {
                if (signFor(a.type) > 0) { dr = dr.add(amt); out.printf("%-30s DR %12s\n", a.name, amt); }
                else { cr = cr.add(amt); out.printf("%-30s CR %12s\n", a.name, amt); }
            } else if (amt.compareTo(BigDecimal.ZERO) < 0) {
                BigDecimal abs = amt.abs();
                if (signFor(a.type) > 0) { cr = cr.add(abs); out.printf("%-30s CR %12s\n", a.name, abs); }
                else { dr = dr.add(abs); out.printf("%-30s DR %12s\n", a.name, abs); }
            }
        }
        out.println("-----------------------------------------------");
        out.printf("%-30s    %12s    %12s\n", "Totals:", dr, cr);
    }

    public void dayBook(LocalDate from, LocalDate to, PrintStream out) {
        out.println("\n=== Day Book: " + from + " to " + to + " ===");
        DateTimeFormatter fmt = DateTimeFormatter.ISO_DATE;
        for (Voucher v : vouchers) {
            if ((v.date.isAfter(from) || v.date.equals(from)) && (v.date.isBefore(to) || v.date.equals(to))) {
                out.printf("%s  %-8s  %s  %s\n", v.date.format(fmt), v.type, v.id, v.narration);
                for (Entry e : v.entries) {
                    out.printf("    %-28s  DR:%10s  CR:%10s\n", e.accountName, e.debit, e.credit);
                }
            }
        }
    }

    public void ledgerStatement(String accountName, LocalDate from, LocalDate to, PrintStream out) {
        Account acc = accounts.get(accountName);
        if (acc == null) throw new IllegalArgumentException("No such account: " + accountName);
        out.println("\n=== Ledger: " + acc + " from " + from + " to " + to + " ===");
        BigDecimal run = BigDecimal.ZERO.setScale(2);
        for (Voucher v : vouchers) {
            if (v.date.isBefore(from) || v.date.isAfter(to)) continue;
            for (Entry e : v.entries) {
                if (e.accountName.equalsIgnoreCase(accountName)) {
                    BigDecimal delta = e.debit.subtract(e.credit).multiply(BigDecimal.valueOf(signFor(acc.type)));
                    run = run.add(delta);
                    out.printf("%s %-8s %-8s DR:%10s CR:%10s | Bal:%10s\n", v.date, v.type, v.id, e.debit, e.credit, run);
                }
            }
        }
        out.println("Closing Balance (natural sign): " + run);
    }

    public void profitAndLoss(LocalDate from, LocalDate to, PrintStream out) {
        BigDecimal income = BigDecimal.ZERO, expense = BigDecimal.ZERO;
        for (Voucher v : vouchers) {
            if (v.date.isBefore(from) || v.date.isAfter(to)) continue;
            for (Entry e : v.entries) {
                Account a = accounts.get(e.accountName);
                if (a == null) continue;
                BigDecimal delta = e.credit.subtract(e.debit); // credit minus debit
                if (a.type == AccountType.INCOME) income = income.add(delta);
                if (a.type == AccountType.EXPENSE) expense = expense.add(delta.negate()); // debit minus credit
            }
        }
        BigDecimal profit = income.subtract(expense);
        out.println("\n=== Profit & Loss: " + from + " to " + to + " ===");
        out.println("Income : " + income.setScale(2, RoundingMode.HALF_UP));
        out.println("Expense: " + expense.setScale(2, RoundingMode.HALF_UP));
        out.println((profit.compareTo(BigDecimal.ZERO) >= 0 ? "Net Profit: " : "Net Loss  : ") + profit.setScale(2, RoundingMode.HALF_UP));
    }

    public void balanceSheet(LocalDate asOn, PrintStream out) {
        Map<String, BigDecimal> bal = computeClosingBalances(asOn);
        BigDecimal assets = BigDecimal.ZERO, liabEq = BigDecimal.ZERO, income = BigDecimal.ZERO, expense = BigDecimal.ZERO;
        for (Account a : accounts.values()) {
            BigDecimal amt = bal.getOrDefault(a.name, BigDecimal.ZERO);
            BigDecimal natural = amt.multiply(BigDecimal.valueOf(signFor(a.type))); // convert to natural sign value
            switch (a.type) {
                case ASSET, CASH, BANK -> assets = assets.add(natural.max(BigDecimal.ZERO));
                case LIABILITY, EQUITY -> liabEq = liabEq.add(natural.max(BigDecimal.ZERO));
                case INCOME -> income = income.add(natural.max(BigDecimal.ZERO));
                case EXPENSE -> expense = expense.add(natural.max(BigDecimal.ZERO));
            }
        }
        BigDecimal retained = income.subtract(expense);
        liabEq = liabEq.add(retained);
        out.println("\n=== Balance Sheet as on " + asOn + " ===");
        out.println("Assets       : " + assets.setScale(2, RoundingMode.HALF_UP));
        out.println("Liab + Equity: " + liabEq.setScale(2, RoundingMode.HALF_UP));
        out.println("(Includes Retained Earnings: " + retained.setScale(2, RoundingMode.HALF_UP) + ")");
    }

    // ===== Persistence =====
    public void saveTo(String file) throws IOException {
        try (ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(file))) {
            oos.writeObject(this);
        }
    }
    public static TallyLite loadFrom(String file) throws IOException, ClassNotFoundException {
        try (ObjectInputStream ois = new ObjectInputStream(new FileInputStream(file))) {
            return (TallyLite) ois.readObject();
        }
    }

    // ===== Demo Data (optional) =====
    public static TallyLite demo() {
        TallyLite t = new TallyLite();
        t.addAccount("Capital", AccountType.EQUITY);
        t.addAccount("Cash", AccountType.CASH);
        t.addAccount("Bank", AccountType.BANK);
        t.addAccount("Sales", AccountType.INCOME);
        t.addAccount("Purchases", AccountType.EXPENSE);
        t.addAccount("Rent", AccountType.EXPENSE);
        t.addAccount("Debtors", AccountType.ASSET);
        t.addAccount("Creditors", AccountType.LIABILITY);
        t.addAccount("Inventory", AccountType.ASSET);

        t.addVoucher(LocalDate.now(), VoucherType.CONTRA, "Introduce capital in cash",
                List.of(new Entry("Cash", bd(50000), bd(0)), new Entry("Capital", bd(0), bd(50000))));

        t.addVoucher(LocalDate.now(), VoucherType.PURCHASE, "Purchase inventory for cash",
                List.of(new Entry("Inventory", bd(15000), bd(0)), new Entry("Cash", bd(0), bd(15000))));

        t.addVoucher(LocalDate.now(), VoucherType.SALES, "Cash sales",
                List.of(new Entry("Cash", bd(8000), bd(0)), new Entry("Sales", bd(0), bd(8000))));

        t.addVoucher(LocalDate.now(), VoucherType.PAYMENT, "Pay monthly rent",
                List.of(new Entry("Rent", bd(3000), bd(0)), new Entry("Cash", bd(0), bd(3000))));

        return t;
    }

    private static BigDecimal bd(double x) { return BigDecimal.valueOf(x).setScale(2, RoundingMode.HALF_UP); }

    // ===== CLI =====
    private static final Scanner SC = new Scanner(System.in);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static void menu() {
        System.out.println("\n==== TallyLite Menu ====");
        System.out.println("1. Create Account");
        System.out.println("2. List Accounts");
        System.out.println("3. Record Voucher");
        System.out.println("4. Day Book");
        System.out.println("5. Ledger Statement");
        System.out.println("6. Trial Balance");
        System.out.println("7. Profit & Loss");
        System.out.println("8. Balance Sheet");
        System.out.println("9. Save Company");
        System.out.println("10. Load Company");
        System.out.println("11. Load Demo Data");
        System.out.println("0. Exit");
        System.out.print("Choose: ");
    }

    private static AccountType readType() {
        System.out.println("Choose Type: 1-ASSET 2-LIABILITY 3-EQUITY 4-INCOME 5-EXPENSE 6-CASH 7-BANK");
        int n = Integer.parseInt(SC.nextLine().trim());
        return switch (n) {
            case 1 -> AccountType.ASSET; case 2 -> AccountType.LIABILITY; case 3 -> AccountType.EQUITY;
            case 4 -> AccountType.INCOME; case 5 -> AccountType.EXPENSE; case 6 -> AccountType.CASH; case 7 -> AccountType.BANK;
            default -> throw new IllegalArgumentException("Invalid type");
        };
    }

    private static VoucherType readVoucherType() {
        System.out.println("Voucher Type: 1-JOURNAL 2-PAYMENT 3-RECEIPT 4-CONTRA 5-SALES 6-PURCHASE");
        int n = Integer.parseInt(SC.nextLine().trim());
        return switch (n) {
            case 1 -> VoucherType.JOURNAL; case 2 -> VoucherType.PAYMENT; case 3 -> VoucherType.RECEIPT;
            case 4 -> VoucherType.CONTRA; case 5 -> VoucherType.SALES; case 6 -> VoucherType.PURCHASE;
            default -> throw new IllegalArgumentException("Invalid voucher type");
        };
    }

    private static Entry readEntry() {
        System.out.print("Account name: ");
        String acc = SC.nextLine().trim();
        System.out.print("Debit (0 if none): ");
        BigDecimal dr = new BigDecimal(SC.nextLine().trim());
        System.out.print("Credit (0 if none): ");
        BigDecimal cr = new BigDecimal(SC.nextLine().trim());
        if (dr.signum() > 0 && cr.signum() > 0) throw new IllegalArgumentException("An entry cannot have both DR and CR > 0");
        if (dr.signum() == 0 && cr.signum() == 0) throw new IllegalArgumentException("Either DR or CR must be > 0");
        return new Entry(acc, dr, cr);
    }

    public static void main(String[] args) {
        TallyLite app = new TallyLite();
        System.out.println("Welcome to TallyLite (Java) — educational accounting app");
        while (true) {
            try {
                menu();
                String choice = SC.nextLine().trim();
                switch (choice) {
                    case "1" -> {
                        System.out.print("Account name: ");
                        String name = SC.nextLine().trim();
                        AccountType t = readType();
                        app.addAccount(name, t);
                        System.out.println("Created: " + name + " (" + t + ")");
                    }
                    case "2" -> {
                        System.out.println("\n-- Accounts --");
                        app.accounts.values().forEach(a -> System.out.println(" * " + a));
                    }
                    case "3" -> {
                        System.out.print("Date (yyyy-MM-dd): ");
                        LocalDate dt = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        VoucherType vt = readVoucherType();
                        System.out.print("Narration: ");
                        String nar = SC.nextLine().trim();
                        List<Entry> els = new ArrayList<>();
                        while (true) {
                            els.add(readEntry());
                            System.out.print("Add another entry? (y/n): ");
                            if (!SC.nextLine().trim().equalsIgnoreCase("y")) break;
                        }
                        Voucher v = app.addVoucher(dt, vt, nar, els);
                        System.out.println("Saved voucher: " + v.id + " (DR=" + v.totalDebit() + ", CR=" + v.totalCredit() + ")");
                    }
                    case "4" -> {
                        System.out.print("From (yyyy-MM-dd): "); LocalDate f = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        System.out.print("To   (yyyy-MM-dd): "); LocalDate t = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        app.dayBook(f, t, System.out);
                    }
                    case "5" -> {
                        System.out.print("Account name: "); String acc = SC.nextLine().trim();
                        System.out.print("From (yyyy-MM-dd): "); LocalDate f = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        System.out.print("To   (yyyy-MM-dd): "); LocalDate t = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        app.ledgerStatement(acc, f, t, System.out);
                    }
                    case "6" -> {
                        System.out.print("As on (yyyy-MM-dd): "); LocalDate d = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        app.trialBalance(d, System.out);
                    }
                    case "7" -> {
                        System.out.print("From (yyyy-MM-dd): "); LocalDate f = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        System.out.print("To   (yyyy-MM-dd): "); LocalDate t = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        app.profitAndLoss(f, t, System.out);
                    }
                    case "8" -> {
                        System.out.print("As on (yyyy-MM-dd): "); LocalDate d = LocalDate.parse(SC.nextLine().trim(), DATE_FMT);
                        app.balanceSheet(d, System.out);
                    }
                    case "9" -> {
                        System.out.print("File name (*.dat): "); String fn = SC.nextLine().trim();
                        app.saveTo(fn);
                        System.out.println("Company saved to " + fn);
                    }
                    case "10" -> {
                        System.out.print("File name to load (*.dat): "); String fn = SC.nextLine().trim();
                        app = TallyLite.loadFrom(fn);
                        System.out.println("Loaded company from " + fn + ". Accounts: " + app.accounts.size() + ", Vouchers: " + app.vouchers.size());
                    }
                    case "11" -> {
                        app = TallyLite.demo();
                        System.out.println("Demo data loaded.");
                    }
                    case "0" -> {
                        System.out.println("Bye!");
                        return;
                    }
                    default -> System.out.println("Invalid choice.");
                }
            } catch (Exception ex) {
                System.out.println("Error: " + ex.getMessage());
            }
        }
    }
}

