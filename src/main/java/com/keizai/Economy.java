package com.keizai;

import java.util.*;

/** 経済の計算本体。Minecraftに依存しないので単体でテストできる。 */
public class Economy {
    public static final String BASE = "G";
    static final double FEE = 0.01;            // 為替手数料
    static final double COLLAPSE_RATIO = 0.30; // 固定相場が崩壊する準備率
    static final double DRIFT = 0.001;         // 1期間あたりの自然成長
    static final double DEATH_CURRENCY = 0.05, DEATH_STOCK = 0.08;
    static final long DEATH_COOLDOWN_MS = 5 * 60 * 1000;

    /** 共同運営できる組織(通貨・会社)。代表者1人 + 共同運営者。 */
    public static abstract class Org {
        public Set<String> managers = new HashSet<>(), invites = new HashSet<>();
        public abstract String owner();
        public boolean canManage(String p) { return p.equals(owner()) || managers.contains(p); }
    }
    public static class Currency extends Org {
        public String owner() { return issuer; }
        public String code, name, issuer;
        public boolean fixed;
        public double rate, supply, reserve, liquidity, policyRate = 0.02;
        public long lastDeath;
    }
    public static class Company extends Org {
        public String owner() { return president; }
        public String id, name, president, currency;
        public double cash, price;
        public long forSale, lastDeath;
        public Map<String, Long> holders = new HashMap<>();
        public long total() { return forSale + holders.values().stream().mapToLong(Long::longValue).sum(); }
    }
    public static class Listing {
        public int id;
        public String seller, sellerName, item, label, currency, company;
        public double price;
    }
    public static class EconomyException extends RuntimeException {
        public EconomyException(String m) { super(m); }
    }

    public Map<String, Currency> currencies = new LinkedHashMap<>();
    public Map<String, Company> companies = new LinkedHashMap<>();
    public Map<String, Map<String, Double>> wallets = new HashMap<>();
    public Map<Integer, Listing> listings = new LinkedHashMap<>();
    public Set<String> joined = new HashSet<>();
    public int nextListing = 1;
    public double emeraldPrice = 100;

    static void require(boolean ok, String msg) { if (!ok) throw new EconomyException(msg); }
    static void positive(double v) { require(Double.isFinite(v) && v > 0, "金額は0より大きくしてください"); }

    public void join(String p) { if (joined.add(p)) add(p, BASE, 10000); }

    public double balance(String p, String c) {
        return wallets.getOrDefault(p, Map.of()).getOrDefault(c, 0.0);
    }
    private void add(String p, String c, double v) {
        wallets.computeIfAbsent(p, k -> new HashMap<>()).merge(c, v, Double::sum);
    }
    private void take(String p, String c, double v) {
        require(balance(p, c) + 1e-9 >= v, c + " の残高が足りません");
        add(p, c, -Math.min(v, balance(p, c)));
    }
    public Currency currency(String code) {
        Currency c = currencies.get(code.toUpperCase(Locale.ROOT));
        require(c != null, "通貨 " + code + " はありません");
        return c;
    }
    private String norm(String code) {
        return code.equalsIgnoreCase(BASE) ? BASE : currency(code).code;
    }
    public Company company(String id) {
        Company c = companies.get(id);
        require(c != null, "会社 " + id + " はありません");
        return c;
    }

    public void pay(String from, String to, String code, double v) {
        positive(v);
        String c = norm(code);
        take(from, c, v);
        add(to, c, v);
    }

    // ---------- 共同運営 ----------
    public void invite(Org o, String p, String target) {
        require(p.equals(o.owner()), "代表者だけが招待できます");
        require(!o.canManage(target), "すでに運営メンバーです");
        o.invites.add(target);
    }
    public void accept(Org o, String p) {
        require(o.invites.remove(p), "招待されていません");
        o.managers.add(p);
    }
    public void kick(Org o, String p, String target) {
        require(p.equals(o.owner()), "代表者だけが解任できます");
        boolean removed = o.managers.remove(target) | o.invites.remove(target);
        require(removed, "その人は共同運営者ではありません");
    }
    public void leave(Org o, String p) {
        require(o.managers.remove(p), "共同運営者ではありません(代表者は抜けられません)");
    }
    /** 運営メンバーが準備金を追加し、相場を支える。戻ってくる通貨はない。 */
    public void support(String p, String code, double v) {
        positive(v);
        Currency c = currency(code);
        require(c.canManage(p), "運営メンバーだけが追加できます");
        take(p, BASE, v);
        c.reserve += v;
    }

    // ---------- 通貨と為替 ----------
    public Currency createCurrency(String p, String code, String name, boolean fixed, double reserve, double rate) {
        positive(reserve); positive(rate);
        code = code.toUpperCase(Locale.ROOT);
        require(code.matches("[A-Z]{2,5}"), "通貨コードは英字2～5文字です");
        require(!code.equals(BASE) && !currencies.containsKey(code), "そのコードは使われています");
        require(reserve >= 1000, "準備金は1000G以上必要です");
        take(p, BASE, reserve);
        Currency c = new Currency();
        c.code = code; c.name = name; c.issuer = p; c.fixed = fixed;
        c.rate = rate; c.reserve = reserve; c.supply = reserve / rate;
        c.liquidity = reserve * 5;
        currencies.put(code, c);
        add(p, code, c.supply);
        return c;
    }

    /** from を amount 支払って to を受け取る。戻り値は受取額。 */
    public double exchange(String p, String from, String to, double amount) {
        positive(amount);
        String f = norm(from), t = norm(to);
        require(!f.equals(t), "同じ通貨同士は交換できません");
        require(balance(p, f) + 1e-9 >= amount, f + " の残高が足りません");
        Currency a = currencies.get(f), b = currencies.get(t);

        double gross = amount; // G換算
        if (a != null) {
            gross = a.fixed ? amount * a.rate : a.liquidity * Math.log1p(amount * a.rate / a.liquidity);
        }
        double net = gross * (1 - FEE);
        if (a != null && net > a.reserve) {
            if (a.fixed) {
                collapse(a);
                throw new EconomyException(f + " の準備金が尽き、固定相場が崩壊しました！");
            }
            throw new EconomyException(f + " の買い手(準備金)が足りません。少額にしてください");
        }

        take(p, f, amount);
        if (a != null) {
            if (!a.fixed) a.rate = a.rate / (1 + amount * a.rate / a.liquidity);
            a.supply = Math.max(0, a.supply - amount);
            a.reserve -= net;
        }
        double got = net;
        if (b != null) {
            // G→独自通貨の場合だけ、ここで手数料を引く
            double in = a == null ? net : gross * (1 - FEE);
            if (b.fixed) got = in / b.rate;
            else {
                double next = b.rate * Math.exp(in / b.liquidity);
                got = b.liquidity * (1 / b.rate - 1 / next);
                b.rate = next;
            }
            b.reserve += a == null ? gross : in;
            b.supply += got;
        }
        add(p, t, got);
        if (a != null) checkPeg(a);
        return got;
    }

    /** 通貨の増発。インフレで価値が薄まる。 */
    public void print(String p, String code, double v) {
        positive(v);
        Currency c = currency(code);
        require(c.canManage(p), "運営メンバーだけが増発できます");
        require(v <= c.supply + 1000, "一度に増発できるのは流通量+1000までです");
        if (!c.fixed && c.supply > 0) c.rate *= c.supply / (c.supply + v);
        c.supply += v;
        add(c.issuer, c.code, v); // 持ち逃げ防止のため、増発分は代表者へ
        checkPeg(c);
    }

    public void setPolicyRate(String p, String code, double percent) {
        Currency c = currency(code);
        require(c.canManage(p), "運営メンバーだけが変更できます");
        require(percent >= 0 && percent <= 20, "政策金利は0～20%です");
        c.policyRate = percent / 100;
    }

    public void setRegime(String p, String code, boolean fixed) {
        Currency c = currency(code);
        require(c.canManage(p), "運営メンバーだけが変更できます");
        require(!fixed || c.reserve >= c.supply * c.rate * 0.5, "固定制には準備率50%以上が必要です");
        c.fixed = fixed;
    }

    private void checkPeg(Currency c) {
        if (c.fixed && c.supply > 0 && c.reserve / (c.supply * c.rate) < COLLAPSE_RATIO) collapse(c);
    }
    private void collapse(Currency c) {
        double ratio = c.supply > 0 ? c.reserve / (c.supply * c.rate) : 1;
        c.rate *= Math.max(0.05, Math.min(1, ratio));
        c.fixed = false;
    }

    // ---------- 死亡ペナルティ ----------
    public List<String> onDeath(String p, long now) {
        List<String> news = new ArrayList<>();
        for (Currency c : currencies.values()) {
            if (!c.canManage(p) || now - c.lastDeath < DEATH_COOLDOWN_MS) continue;
            c.lastDeath = now;
            double drop = p.equals(c.issuer) ? DEATH_CURRENCY : DEATH_CURRENCY / 2;
            if (c.fixed) { // 固定制: 資本逃避で準備金が減る
                c.reserve *= 1 - drop;
                checkPeg(c);
                news.add(c.code + " から資本が流出(準備金-" + drop * 100 + "%)" + (c.fixed ? "" : " → 固定相場が崩壊"));
            } else {
                c.rate *= 1 - drop;
                news.add(c.code + " が" + drop * 100 + "%下落");
            }
        }
        for (Company c : companies.values()) {
            if (!c.canManage(p) || now - c.lastDeath < DEATH_COOLDOWN_MS) continue;
            c.lastDeath = now;
            double drop = p.equals(c.president) ? DEATH_STOCK : DEATH_STOCK / 2;
            c.price = Math.max(0.01, c.price * (1 - drop));
            news.add(c.name + " の株価が" + drop * 100 + "%下落");
        }
        return news;
    }

    // ---------- 会社と株 ----------
    public void createCompany(String p, String id, String name, String code, double capital) {
        positive(capital);
        require(!companies.containsKey(id), "そのIDは使われています");
        require(capital >= 100, "資本金は100以上必要です");
        String cur = norm(code);
        take(p, cur, capital);
        Company c = new Company();
        c.id = id; c.name = name; c.president = p; c.currency = cur;
        c.cash = capital; c.price = capital / 1000;
        c.holders.put(p, 1000L);
        companies.put(id, c);
    }

    /** 新株発行(上場・増資)。市場で買われた代金は会社に入る。 */
    public void issue(String p, String id, long n) {
        Company c = company(id);
        require(c.canManage(p), "運営メンバーだけが発行できます");
        require(n > 0 && n <= c.total(), "一度に発行できるのは発行済み株数までです");
        c.price *= Math.sqrt((double) c.total() / (c.total() + n)); // 希薄化
        c.forSale += n;
    }

    public double buyStock(String p, String id, long n) {
        Company c = company(id);
        require(n > 0 && n <= c.forSale, "売りに出ている株は " + c.forSale + " 株です");
        double depth = c.total(), next = c.price * Math.exp(n / depth);
        double cost = (next - c.price) * depth;
        take(p, c.currency, cost);
        c.cash += cost; c.price = next; c.forSale -= n;
        c.holders.merge(p, n, Long::sum);
        return cost;
    }

    public double sellStock(String p, String id, long n) {
        Company c = company(id);
        long have = c.holders.getOrDefault(p, 0L);
        require(n > 0 && n <= have, "保有株は " + have + " 株です");
        double depth = c.total(), next = c.price * Math.exp(-n / depth);
        double gain = (c.price - next) * depth;
        require(gain <= c.cash + 1e-9, "会社の現金が足りず、買い手がつきません");
        c.cash = Math.max(0, c.cash - gain); c.price = next; c.forSale += n;
        if (have == n) c.holders.remove(p); else c.holders.put(p, have - n);
        add(p, c.currency, gain);
        return gain;
    }

    public void dividend(String p, String id, double amount) {
        positive(amount);
        Company c = company(id);
        require(c.canManage(p), "運営メンバーだけが配当できます");
        require(amount <= c.cash, "会社の現金が足りません");
        long held = c.total() - c.forSale;
        require(held > 0, "株主がいません");
        c.holders.forEach((h, n) -> add(h, c.currency, amount * n / held));
        c.cash -= amount;
        c.price = Math.max(0.01, c.price - amount / held); // 配当落ち
    }

    // ---------- 市場(物の売買) ----------
    public Listing list(String p, String playerName, String item, String label, String code, double price, String companyId) {
        positive(price);
        Listing l = new Listing();
        if (companyId != null) {
            Company c = company(companyId);
            require(c.canManage(p), "運営メンバーだけが会社名義で出品できます");
            l.company = c.id; l.currency = c.currency;
        } else l.currency = norm(code);
        l.id = nextListing++; l.seller = p; l.sellerName = playerName;
        l.item = item; l.label = label; l.price = price;
        listings.put(l.id, l);
        return l;
    }

    public Listing buy(String p, int id) {
        Listing l = listings.get(id);
        require(l != null, "その出品はありません");
        require(!p.equals(l.seller), "自分の出品は買えません(cancelを使ってください)");
        take(p, l.currency, l.price);
        if (l.company == null) add(l.seller, l.currency, l.price);
        else {
            Company c = company(l.company);
            c.cash += l.price; // 売上で株価が上がる
            c.price *= 1 + Math.min(0.03, l.price / (c.price * c.total()) * 0.1);
        }
        listings.remove(id);
        return l;
    }

    public Listing cancel(String p, int id) {
        Listing l = listings.get(id);
        require(l != null && p.equals(l.seller), "自分の出品ではありません");
        listings.remove(id);
        return l;
    }

    // ---------- 銀行(エメラルド) ----------
    public double depositEmeralds(String p, int n) {
        require(n > 0, "1個以上を指定してください");
        double next = emeraldPrice * Math.exp(-n / 2000.0);
        double gain = (emeraldPrice - next) * 2000;
        emeraldPrice = next;
        add(p, BASE, gain);
        return gain;
    }
    public double withdrawEmeralds(String p, int n) {
        require(n > 0, "1個以上を指定してください");
        double next = emeraldPrice * Math.exp(n / 2000.0);
        double cost = (next - emeraldPrice) * 2000;
        take(p, BASE, cost);
        emeraldPrice = next;
        return cost;
    }

    // ---------- 時間経過 ----------
    public void tick(Random r) {
        for (Currency c : currencies.values()) {
            double before = c.supply, interest = 0;
            for (Map<String, Double> w : wallets.values()) {
                Double b = w.get(c.code);
                if (b == null) continue;
                double i = b * c.policyRate * 0.01;
                w.put(c.code, b + i);
                interest += i;
            }
            c.supply += interest;
            if (!c.fixed) {
                double change = DRIFT + (c.policyRate - 0.02) * 0.02 + r.nextGaussian() * 0.004;
                if (before > 0) c.rate *= before / c.supply;
                c.rate = Math.max(0.0001, c.rate * (1 + Math.max(-0.05, Math.min(0.05, change))));
            }
            checkPeg(c);
        }
        for (Company c : companies.values()) {
            c.price = Math.max(0.01, c.price * (1 + DRIFT + r.nextGaussian() * 0.01));
        }
        emeraldPrice += (100 - emeraldPrice) * 0.02;
    }
}
