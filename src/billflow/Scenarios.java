package billflow;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;

/**
 * The four Part C scenarios, implemented with SQL plus a little Java.
 * Each method prints its result straight to the console.
 */
public class Scenarios {

    // ==================== format helpers ====================

    static BigDecimal money(Object v) {
        if (v == null) return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal b = (v instanceof BigDecimal bd) ? bd : new BigDecimal(v.toString());
        return b.setScale(2, RoundingMode.HALF_UP);
    }

    static LocalDate date(Object v) {
        if (v == null) return null;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        return LocalDate.parse(v.toString());
    }

    /** Left-aligns by display width (CJK counts as 2 columns) so the tables stay straight. */
    static String pad(String s, int width) {
        int w = s.codePoints().map(cp -> (cp > 0x2E80 ? 2 : 1)).sum();
        StringBuilder sb = new StringBuilder(s);
        for (int i = w; i < width; i++) sb.append(' ');
        return sb.toString();
    }

    static String right(String s, int width) {
        StringBuilder sb = new StringBuilder();
        int w = s.codePoints().map(cp -> (cp > 0x2E80 ? 2 : 1)).sum();
        for (int i = w; i < width; i++) sb.append(' ');
        return sb.append(s).toString();
    }

    static String yuan(BigDecimal v) {
        return "$" + v.setScale(2, RoundingMode.HALF_UP);
    }

    static void rule(char c, int n) {
        System.out.println(String.valueOf(c).repeat(n));
    }

    // ==================== scenario 1: current occupants and their fractions ====================

    public static List<Map<String, Object>> currentOccupants(Db db, String address) throws SQLException {
        System.out.println("\n【场景 1】" + address + " 的当前住户");
        rule('-', 72);

        List<Map<String, Object>> info = db.query(
                "SELECT a.address, a.contact_person_id, " +
                "       (SELECT string_agg(p.name, '、') FROM owns o JOIN person p ON p.person_id=o.person_id " +
                "         WHERE o.address=a.address) AS owners, " +
                "       (SELECT count(*) FROM apartment ap WHERE ap.address=a.address) AS is_apt, " +
                "       (SELECT complex_address FROM apartment ap WHERE ap.address=a.address) AS complex_addr, " +
                "       (SELECT dwelling_type FROM stand_alone s WHERE s.address=a.address) AS dwelling_type " +
                "FROM accommodation a WHERE a.address = ?", address);
        if (info.isEmpty()) {
            System.out.println("找不到这个地址：" + address);
            return List.of();
        }
        Map<String, Object> meta = info.get(0);
        boolean isApt = ((Number) meta.get("is_apt")).intValue() > 0;
        System.out.println("房型      : " + (isApt
                ? "公寓（" + meta.get("complex_addr") + "）"
                : "独立住宅（" + meta.get("dwelling_type") + "）"));
        System.out.println("房东      : " + (meta.get("owners") == null ? "—" : meta.get("owners")));

        List<Map<String, Object>> rows = db.query(
                "SELECT p.name, o.start_date, o.end_date, o.responsibility_fraction " +
                "FROM occupancy o JOIN person p ON p.person_id = o.person_id " +
                "WHERE o.address = ? AND o.start_date <= CURRENT_DATE " +
                "  AND (o.end_date IS NULL OR o.end_date >= CURRENT_DATE) " +
                "ORDER BY o.responsibility_fraction DESC", address);

        if (rows.isEmpty()) {
            System.out.println("\n当前没有住户 —— 按设计，这个房子此时的所有费用由房东承担。");
            return rows;
        }

        System.out.println();
        System.out.println(pad("住户", 16) + pad("入住日期", 14) + pad("退租日期", 14) + right("分摊比例", 10));
        rule('-', 72);
        BigDecimal sum = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            String end = date(r.get("end_date")) == null ? "仍在住" : date(r.get("end_date")).toString();
            BigDecimal f = money(r.get("responsibility_fraction"));
            sum = sum.add(f);
            System.out.println(pad((String) r.get("name"), 16)
                    + pad(date(r.get("start_date")).toString(), 14)
                    + pad(end, 14)
                    + right(f.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%", 10));
        }
        rule('-', 72);
        System.out.println("合计比例  : " + sum.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%"
                + (sum.compareTo(BigDecimal.ONE) == 0 ? "  ✓ 正好 100%" : "  （不是 100%，按比例归一化分摊）"));
        return rows;
    }

    // ==================== scenario 2: who pays this bill, and how much ====================

    public static void billSplit(Db db, String billId) throws SQLException {
        Map<String, Object> bill = bill(db, billId);
        if (bill == null) return;

        String address = (String) bill.get("address");
        LocalDate issue = date(bill.get("issue_date"));

        List<Map<String, Object>> occs = db.query(
                "SELECT o.person_id, p.name, o.responsibility_fraction " +
                "FROM occupancy o JOIN person p ON p.person_id = o.person_id " +
                "WHERE o.address = ? AND o.start_date <= ? AND (o.end_date IS NULL OR o.end_date >= ?)",
                address, issue, issue);

        List<Map<String, Object>> owners = db.query(
                "SELECT o.person_id, p.name FROM owns o JOIN person p ON p.person_id=o.person_id " +
                "WHERE o.address = ?", address);

        List<Map<String, Object>> items = db.query(
                "SELECT i.item_number, i.category_name, c.split_method, i.amount " +
                "FROM bill_item i JOIN charge_category c ON c.category_name = i.category_name " +
                "WHERE i.bill_id = ? ORDER BY i.item_number", billId);

        Set<Integer> ownerIds = new HashSet<>();
        for (Map<String, Object> o : owners) ownerIds.add(((Number) o.get("person_id")).intValue());

        System.out.println("\n【场景 2】账单 " + billId + " 的分摊（签发日 " + issue + "）");
        rule('-', 72);

        LinkedHashMap<Integer, String> names = new LinkedHashMap<>();
        LinkedHashMap<Integer, BigDecimal> shares = new LinkedHashMap<>();
        BigDecimal grand = BigDecimal.ZERO;

        if (occs.isEmpty()) {
            // no occupants on the issue date: the owner carries the entire bill
            System.out.println("签发日没有任何住户，由房东承担全额。");
            BigDecimal total = BigDecimal.ZERO;
            for (Map<String, Object> it : items) total = total.add(money(it.get("amount")));
            if (owners.isEmpty()) {
                System.out.println("⚠ 该房产没有登记房东，无法分摊。");
                return;
            }
            BigDecimal each = total.divide(BigDecimal.valueOf(owners.size()), 2, RoundingMode.HALF_UP);
            for (Map<String, Object> o : owners) {
                int id = ((Number) o.get("person_id")).intValue();
                names.put(id, (String) o.get("name"));
                shares.put(id, each);
            }
            grand = total;
        } else {
            for (Map<String, Object> it : items) {
                String category = (String) it.get("category_name");
                String method = (String) it.get("split_method");
                BigDecimal amount = money(it.get("amount"));
                boolean isRent = "rent".equalsIgnoreCase(category);

                // an owner-occupant does not pay rent to themselves
                List<Map<String, Object>> payers = new ArrayList<>();
                for (Map<String, Object> o : occs) {
                    int pid = ((Number) o.get("person_id")).intValue();
                    if (isRent && ownerIds.contains(pid)) continue;
                    payers.add(o);
                }
                if (payers.isEmpty()) {
                    System.out.println("条目 " + it.get("item_number") + "（" + category + "）：只有房东自住且属于租金，无人需要支付 " + yuan(amount));
                    continue;
                }

                BigDecimal sumF = BigDecimal.ZERO;
                for (Map<String, Object> p : payers) sumF = sumF.add(money(p.get("responsibility_fraction")));
                if (method.equals("PROPORTIONAL") && sumF.compareTo(BigDecimal.ZERO) == 0) sumF = BigDecimal.ONE;

                BigDecimal allocated = BigDecimal.ZERO;
                for (int i = 0; i < payers.size(); i++) {
                    Map<String, Object> p = payers.get(i);
                    int pid = ((Number) p.get("person_id")).intValue();
                    BigDecimal part;
                    if (method.equals("EQUAL")) {
                        part = amount.divide(BigDecimal.valueOf(payers.size()), 2, RoundingMode.HALF_UP);
                    } else {
                        part = amount.multiply(money(p.get("responsibility_fraction")))
                                .divide(sumF, 2, RoundingMode.HALF_UP);
                    }
                    // rounding difference goes to the last payer so the shares add up exactly
                    if (i == payers.size() - 1) part = amount.subtract(allocated);
                    allocated = allocated.add(part);
                    names.putIfAbsent(pid, (String) p.get("name"));
                    shares.merge(pid, part, BigDecimal::add);
                }
                grand = grand.add(amount);
            }
        }

        if (shares.isEmpty()) {
            System.out.println("\n这张账单没有任何人需要付款。");
            return;
        }

        System.out.println();
        System.out.println(pad("付款人", 16) + pad("身份", 10) + right("应付金额", 12));
        rule('-', 72);
        for (Map.Entry<Integer, BigDecimal> e : shares.entrySet()) {
            String role = ownerIds.contains(e.getKey()) ? "房东" : "住户";
            if (ownerIds.contains(e.getKey()) && occs.stream()
                    .anyMatch(o -> ((Number) o.get("person_id")).intValue() == e.getKey())) {
                role = "房东·住户";
            }
            System.out.println(pad(names.get(e.getKey()), 16) + pad(role, 10) + right(yuan(e.getValue()), 12));
        }
        rule('-', 72);
        System.out.println(pad("合计", 16) + pad("", 10) + right(yuan(grand), 12));
    }

    // ==================== scenario 3: taxable items and total tax ====================

    public static void billTax(Db db, String billId) throws SQLException {
        Map<String, Object> bill = bill(db, billId);
        if (bill == null) return;

        List<Map<String, Object>> items = db.query(
                "SELECT i.item_number, i.category_name, i.amount, i.tax_rate " +
                "FROM bill_item i WHERE i.bill_id = ? ORDER BY i.item_number", billId);

        System.out.println("\n【场景 3】账单 " + billId + " 的税项明细");
        rule('-', 72);
        System.out.println(pad("条目", 8) + pad("类目", 16) + right("金额", 12) + right("税率", 8) + right("税额", 12));
        rule('-', 72);

        BigDecimal taxTotal = BigDecimal.ZERO;
        BigDecimal baseTotal = BigDecimal.ZERO;
        for (Map<String, Object> it : items) {
            BigDecimal amount = money(it.get("amount"));
            BigDecimal rate = money(it.get("tax_rate"));
            BigDecimal tax = amount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
            taxTotal = taxTotal.add(tax);
            baseTotal = baseTotal.add(amount);
            String rateTxt = rate.compareTo(BigDecimal.ZERO) == 0 ? "免税"
                    : rate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
            System.out.println(pad(String.valueOf(it.get("item_number")), 8)
                    + pad((String) it.get("category_name"), 16)
                    + right(yuan(amount), 12)
                    + right(rateTxt, 8)
                    + right(yuan(tax), 12));
        }
        rule('-', 72);
        System.out.println(pad("小计", 8) + pad("", 16) + right(yuan(baseTotal), 12)
                + right("", 8) + right(yuan(taxTotal), 12));
        System.out.println("\n整张账单应交金额（含税）: " + yuan(baseTotal.add(taxTotal)));
    }

    // ==================== scenario 4: payment history and settlement status ====================

    public static void billHistory(Db db, String billId) throws SQLException {
        Map<String, Object> bill = bill(db, billId);
        if (bill == null) return;

        BigDecimal base = money(db.scalar(
                "SELECT COALESCE(SUM(amount),0) FROM bill_item WHERE bill_id = ?", billId));
        BigDecimal tax = money(db.scalar(
                "SELECT COALESCE(SUM(amount * tax_rate),0) FROM bill_item WHERE bill_id = ?", billId));
        BigDecimal beforeRefund = base.add(tax);
        BigDecimal refunded = money(db.scalar(
                "SELECT COALESCE(SUM(r.amount),0) FROM refund r WHERE r.bill_id = ?", billId));
        BigDecimal net = beforeRefund.subtract(refunded);
        BigDecimal paid = money(db.scalar(
                "SELECT COALESCE(SUM(amount),0) FROM payment WHERE bill_id = ?", billId));

        System.out.println("\n【场景 4】账单 " + billId + " 的完整流水");
        rule('-', 72);
        System.out.println("账单金额（条目合计）: " + yuan(base));
        System.out.println("税额              : " + yuan(tax));
        System.out.println("退款              : " + (refunded.signum() > 0 ? "-" : "") + yuan(refunded));
        System.out.println("应收净额          : " + yuan(net));
        System.out.println("已收金额          : " + yuan(paid));

        List<Map<String, Object>> pays = db.query(
                "SELECT p.payment_date, pe.name, p.amount FROM payment p " +
                "JOIN person pe ON pe.person_id = p.person_id " +
                "WHERE p.bill_id = ? ORDER BY p.payment_date, p.payment_id", billId);
        System.out.println();
        System.out.println("支付记录：");
        if (pays.isEmpty()) System.out.println("  （无）");
        for (Map<String, Object> p : pays) {
            System.out.println("  " + date(p.get("payment_date")) + "  " + pad((String) p.get("name"), 14)
                    + right(yuan(money(p.get("amount"))), 10));
        }

        List<Map<String, Object>> rems = db.query(
                "SELECT reminder_number, updated_deadline, amount_remaining FROM reminder " +
                "WHERE bill_id = ? ORDER BY reminder_number", billId);
        System.out.println("\n催缴提醒：");
        if (rems.isEmpty()) System.out.println("  （无）");
        for (Map<String, Object> r : rems) {
            System.out.println("  #" + r.get("reminder_number") + "  新期限 " + date(r.get("updated_deadline"))
                    + "  尚欠 " + yuan(money(r.get("amount_remaining"))));
        }

        List<Map<String, Object>> refs = db.query(
                "SELECT r.refund_id, r.item_number, r.refund_date, r.amount " +
                "FROM refund r WHERE r.bill_id = ? ORDER BY r.refund_id", billId);
        System.out.println("\n退款：");
        if (refs.isEmpty()) System.out.println("  （无）");
        for (Map<String, Object> r : refs) {
            System.out.println("  #" + r.get("refund_id") + "  针对条目 " + r.get("item_number")
                    + "  日期 " + date(r.get("refund_date")) + "  金额 " + yuan(money(r.get("amount"))));
            List<Map<String, Object>> allocs = db.query(
                    "SELECT a.person_id, p.name, a.allocated_amount, a.amount_disbursed " +
                    "FROM allocation a JOIN person p ON p.person_id = a.person_id " +
                    "WHERE a.refund_id = ? ORDER BY a.person_id", r.get("refund_id"));
            for (Map<String, Object> a : allocs) {
                BigDecimal alloc = money(a.get("allocated_amount"));
                BigDecimal disb = money(a.get("amount_disbursed"));
                BigDecimal delta = alloc.subtract(disb);
                System.out.println("     " + pad((String) a.get("name"), 12)
                        + " 应退 " + yuan(alloc) + "  已退 " + yuan(disb)
                        + (delta.compareTo(BigDecimal.ZERO) > 0 ? "  未退 " + yuan(delta) : ""));
            }
        }

        BigDecimal outstanding = net.subtract(paid);
        System.out.println();
        rule('=', 72);
        if (outstanding.compareTo(new BigDecimal("0.005")) <= 0) {
            System.out.println("结论：已结清 ✓   " + (outstanding.signum() < 0
                    ? "并且多付了 " + yuan(outstanding.negate()) + "，应退还给付款人"
                    : "分文不差"));
        } else {
            System.out.println("结论：尚未结清，还差 " + yuan(outstanding));
        }
    }

    // ==================== internal helpers ====================

    private static Map<String, Object> bill(Db db, String billId) throws SQLException {
        List<Map<String, Object>> rows = db.query(
                "SELECT bill_id, address, issue_date, due_date FROM bill WHERE bill_id = ?", billId);
        if (rows.isEmpty()) {
            System.out.println("找不到账单：" + billId);
            return null;
        }
        return rows.get(0);
    }

    public static void listBills(Db db) throws SQLException {
        List<Map<String, Object>> rows = db.query(
                "SELECT b.bill_id, b.address, b.issue_date, b.due_date, " +
                "       (SELECT COALESCE(SUM(amount * (1 + tax_rate)),0) FROM bill_item i WHERE i.bill_id=b.bill_id) AS gross, " +
                "       (SELECT COALESCE(SUM(amount),0) FROM payment p WHERE p.bill_id=b.bill_id) AS paid " +
                "FROM bill b ORDER BY b.issue_date DESC, b.bill_id", new Object[0]);
        System.out.println("\n所有账单");
        rule('-', 84);
        System.out.println(pad("账单号", 9) + pad("地址", 24) + pad("签发", 12) + pad("到期", 12)
                + right("含税应收", 12) + right("已收", 11));
        rule('-', 84);
        for (Map<String, Object> r : rows) {
            System.out.println(pad((String) r.get("bill_id"), 9)
                    + pad((String) r.get("address"), 24)
                    + pad(date(r.get("issue_date")).toString(), 12)
                    + pad(date(r.get("due_date")).toString(), 12)
                    + right(yuan(money(r.get("gross"))), 12)
                    + right(yuan(money(r.get("paid"))), 11));
        }
        rule('-', 84);
    }

    public static void recordPayment(Db db, String billId, int personId, BigDecimal amount) throws SQLException {
        db.update("INSERT INTO payment (person_id, bill_id, payment_date, amount) VALUES (?,?,CURRENT_DATE,?)",
                personId, billId, amount);
        System.out.println("已记录：" + yuan(amount) + " → 账单 " + billId + " 付款人 #" + personId);
    }

    public static void listPeople(Db db) throws SQLException {
        List<Map<String, Object>> rows = db.query(
                "SELECT p.person_id, p.name, " +
                "  EXISTS(SELECT 1 FROM owner o WHERE o.person_id=p.person_id) AS is_owner, " +
                "  EXISTS(SELECT 1 FROM occupant o WHERE o.person_id=p.person_id) AS is_occupant, " +
                "  EXISTS(SELECT 1 FROM manager m WHERE m.person_id=p.person_id) AS is_manager " +
                "FROM person p ORDER BY p.person_id", new Object[0]);
        System.out.println("\n人员");
        rule('-', 56);
        for (Map<String, Object> r : rows) {
            List<String> roles = new ArrayList<>();
            if (Boolean.TRUE.equals(r.get("is_owner"))) roles.add("房东");
            if (Boolean.TRUE.equals(r.get("is_occupant"))) roles.add("住户");
            if (Boolean.TRUE.equals(r.get("is_manager"))) roles.add("经理");
            System.out.println("#" + r.get("person_id") + "  " + pad((String) r.get("name"), 18)
                    + String.join(" / ", roles));
        }
        rule('-', 56);
    }
}
