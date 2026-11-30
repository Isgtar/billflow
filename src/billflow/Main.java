package billflow;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Command line entry point.
 *
 * Usage:
 *   java -cp "out;lib/postgresql-42.7.4.jar" billflow.Main
 *   java ... billflow.Main --init     rebuild tables and load demo data
 *   java ... billflow.Main --demo     skip the menu, print all scenarios
 *
 * Connection settings resolve in this order:
 *   command line args > environment variables > db.properties > defaults
 */
public class Main {

    public static void main(String[] args) throws Exception {
        Args a = Args.parse(args);

        String url = first(a.url, System.getenv("BILLFLOW_URL"), prop("url"), "jdbc:postgresql://127.0.0.1:5432/billflow");
        String user = first(a.user, System.getenv("BILLFLOW_USER"), prop("user"), "postgres");
        String pass = first(a.pass, System.getenv("BILLFLOW_PASSWORD"), prop("password"), "");

        try (Db db = new Db(url, user, pass)) {
            System.out.println("BillFlow · 共享住宿账单与支付系统");
            System.out.println("已连接：" + url);

            if (a.init) {
                Path sql = Path.of("sql");
                System.out.println("正在重建表结构…");
                db.runScript(sql.resolve("schema.sql"));
                System.out.println("正在导入演示数据…");
                db.runScript(sql.resolve("seed.sql"));
                System.out.println("完成。");
            }

            if (a.demo) {
                Scenarios.listBills(db);
                Scenarios.currentOccupants(db, "U1, 12 Broadway St.");
                Scenarios.billSplit(db, "B01");
                Scenarios.billSplit(db, "B04");
                Scenarios.billSplit(db, "B05");   // vacant unit: the owner pays everything
                Scenarios.billSplit(db, "B06");   // owner-occupied rent: nobody pays
                Scenarios.billTax(db, "B02");
                Scenarios.billHistory(db, "B03");
                Scenarios.billHistory(db, "B02");
                return;
            }

            menu(db);
        }
    }

    private static void menu(Db db) throws Exception {
        Scanner sc = new Scanner(System.in);
        while (true) {
            System.out.println();
            System.out.println("────────────────────────────────────────────────");
            System.out.println(" 1  查看所有账单");
            System.out.println(" 2  当前住户与分摊比例（按地址）");
            System.out.println(" 3  账单分摊：谁付、各付多少");
            System.out.println(" 4  账单税额：可税项与合计");
            System.out.println(" 5  支付历史与结清状态");
            System.out.println(" 6  记录一笔支付");
            System.out.println(" 7  查看人员");
            System.out.println(" 0  退出");
            System.out.print("请选择 > ");
            String choice = sc.nextLine().strip();

            switch (choice) {
                case "1" -> Scenarios.listBills(db);
                case "2" -> {
                    System.out.print("地址（回车用默认 U1, 12 Broadway St.）> ");
                    String addr = sc.nextLine().strip();
                    if (addr.isEmpty()) addr = "U1, 12 Broadway St.";
                    Scenarios.currentOccupants(db, addr);
                }
                case "3" -> {
                    System.out.print("账单号 > ");
                    Scenarios.billSplit(db, sc.nextLine().strip().toUpperCase(Locale.ROOT));
                }
                case "4" -> {
                    System.out.print("账单号 > ");
                    Scenarios.billTax(db, sc.nextLine().strip().toUpperCase(Locale.ROOT));
                }
                case "5" -> {
                    System.out.print("账单号 > ");
                    Scenarios.billHistory(db, sc.nextLine().strip().toUpperCase(Locale.ROOT));
                }
                case "6" -> {
                    System.out.print("账单号 > ");
                    String bill = sc.nextLine().strip().toUpperCase(Locale.ROOT);
                    System.out.print("付款人编号（7 可查）> ");
                    int pid = Integer.parseInt(sc.nextLine().strip());
                    System.out.print("金额（如 80.00）> ");
                    BigDecimal amt = new BigDecimal(sc.nextLine().strip());
                    Scenarios.recordPayment(db, bill, pid, amt);
                }
                case "7" -> Scenarios.listPeople(db);
                case "0" -> {
                    System.out.println("再见。");
                    return;
                }
                default -> System.out.println("没有这个选项。");
            }
        }
    }

    private static String first(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) return v;
        }
        return "";
    }

    /** Reads db.properties from the working directory first, then from the classpath. */
    private static String prop(String key) {
        try {
            Path file = Path.of("db.properties");
            Properties p = new Properties();
            if (Files.exists(file)) {
                try (InputStream in = Files.newInputStream(file)) {
                    p.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                }
            } else {
                try (InputStream in = Main.class.getClassLoader().getResourceAsStream("db.properties")) {
                    if (in == null) return null;
                    p.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            return p.getProperty(key);
        } catch (Exception e) {
            return null;
        }
    }

    private static final class Args {
        String url, user, pass;
        boolean init, demo;

        static Args parse(String[] argv) {
            Args a = new Args();
            for (int i = 0; i < argv.length; i++) {
                switch (argv[i]) {
                    case "--init" -> a.init = true;
                    case "--demo" -> a.demo = true;
                    case "--url" -> a.url = argv[++i];
                    case "--user" -> a.user = argv[++i];
                    case "--pass" -> a.pass = argv[++i];
                    default -> System.out.println("忽略未知参数：" + argv[i]);
                }
            }
            return a;
        }
    }
}
