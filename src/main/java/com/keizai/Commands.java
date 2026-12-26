package com.keizai;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;

public class Commands {
    private interface Action {
        void run(CommandContext<CommandSourceStack> c, ServerPlayer p, String id) throws CommandSyntaxException;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> lit(String s) {
        return net.minecraft.commands.Commands.literal(s);
    }
    private static <T> RequiredArgumentBuilder<CommandSourceStack, T> arg(String s, ArgumentType<T> t) {
        return net.minecraft.commands.Commands.argument(s, t);
    }
    private static com.mojang.brigadier.Command<CommandSourceStack> run(Action a) {
        return c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            try {
                economy().join(p.getStringUUID());
                a.run(c, p, p.getStringUUID());
                return 1;
            } catch (Economy.EconomyException e) {
                c.getSource().sendFailure(Component.literal(e.getMessage()));
                return 0;
            }
        };
    }
    private static Economy economy() { return KeizaiMod.economy; }
    private static void msg(ServerPlayer p, String s) { p.sendSystemMessage(Component.literal(s)); }
    private static String f(double v) { return String.format(Locale.ROOT, "%,.2f", v); }
    private static String str(CommandContext<?> c, String n) { return StringArgumentType.getString(c, n); }
    private static double num(CommandContext<?> c, String n) { return DoubleArgumentType.getDouble(c, n); }
    private static long count(CommandContext<?> c) { return IntegerArgumentType.getInteger(c, "count"); }
    private static DoubleArgumentType money() { return DoubleArgumentType.doubleArg(0.01, 1_000_000_000); }
    private static IntegerArgumentType amount() { return IntegerArgumentType.integer(1, 1_000_000); }
    private static StringArgumentType word() { return StringArgumentType.word(); }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        // ---- 財布・送金・為替 ----
        d.register(lit("money").executes(run((c, p, id) -> {
            msg(p, "§e--- 所持金 ---");
            economy().wallets.get(id).forEach((code, v) -> msg(p, code + ": " + f(v)));
        })));
        d.register(lit("pay").then(arg("to", EntityArgument.player()).then(arg("code", word())
                .then(arg("value", money()).executes(run((c, p, id) -> {
                    ServerPlayer to = EntityArgument.getPlayer(c, "to");
                    economy().pay(id, to.getStringUUID(), str(c, "code"), num(c, "value"));
                    msg(p, "送金しました");
                    msg(to, p.getGameProfile().getName() + " から " + f(num(c, "value")) + " "
                            + str(c, "code").toUpperCase(Locale.ROOT) + " を受け取りました");
                }))))));
        d.register(lit("fx").then(arg("from", word()).then(arg("to", word())
                .then(arg("value", money()).executes(run((c, p, id) -> {
                    double got = economy().exchange(id, str(c, "from"), str(c, "to"), num(c, "value"));
                    msg(p, "両替完了: " + f(got) + " " + str(c, "to").toUpperCase(Locale.ROOT) + " を受け取りました");
                }))))));

        // ---- 通貨 ----
        var create = arg("code", word());
        for (boolean fixed : new boolean[]{false, true}) {
            create.then(lit(fixed ? "fixed" : "float").then(arg("reserve", money()).then(arg("rate", money())
                    .then(arg("name", StringArgumentType.greedyString()).executes(run((c, p, id) -> {
                        Economy.Currency cur = economy().createCurrency(id, str(c, "code"), str(c, "name"),
                                fixed, num(c, "reserve"), num(c, "rate"));
                        msg(p, cur.name + "(" + cur.code + ")を発行しました。発行量 " + f(cur.supply));
                    }))))));
        }
        var regime = arg("code", word());
        for (boolean fixed : new boolean[]{false, true}) {
            regime.then(lit(fixed ? "fixed" : "float").executes(run((c, p, id) -> {
                economy().setRegime(id, str(c, "code"), fixed);
                msg(p, fixed ? "固定相場制にしました" : "変動相場制にしました");
            })));
        }
        d.register(lit("currency")
                .then(lit("create").then(create))
                .then(lit("regime").then(regime))
                .then(lit("print").then(arg("code", word()).then(arg("value", money()).executes(run((c, p, id) -> {
                    economy().print(id, str(c, "code"), num(c, "value"));
                    msg(p, "増発しました");
                })))))
                .then(lit("interest").then(arg("code", word()).then(arg("percent", DoubleArgumentType.doubleArg(0, 20))
                        .executes(run((c, p, id) -> {
                            economy().setPolicyRate(id, str(c, "code"), num(c, "percent"));
                            msg(p, "政策金利を変更しました");
                        })))))
                .then(lit("list").executes(run((c, p, id) -> {
                    msg(p, "§e--- 通貨一覧 (Gは基軸通貨) ---");
                    economy().currencies.values().forEach(x -> msg(p, String.format(Locale.ROOT,
                            "%s %s [%s] 1%s=%.4fG 流通%s 準備率%.0f%% 金利%.1f%%",
                            x.code, x.name, x.fixed ? "固定" : "変動", x.code, x.rate, f(x.supply),
                            x.supply > 0 ? x.reserve / (x.supply * x.rate) * 100 : 100, x.policyRate * 100)));
                }))));

        // ---- 共同運営 ----
        team(d, "currency", "code", key -> economy().currency(key));
        team(d, "company", "id", key -> economy().company(key));
        d.register(lit("currency").then(lit("support").then(arg("code", word()).then(arg("value", money())
                .executes(run((c, p, id) -> {
                    economy().support(id, str(c, "code"), num(c, "value"));
                    msg(p, "準備金を追加しました");
                }))))));

        // ---- 会社 ----
        d.register(lit("company")
                .then(lit("create").then(arg("id", word()).then(arg("code", word()).then(arg("value", money())
                        .then(arg("name", StringArgumentType.greedyString()).executes(run((c, p, id) -> {
                            economy().createCompany(id, str(c, "id"), str(c, "name"), str(c, "code"), num(c, "value"));
                            msg(p, "会社を設立し、1000株を受け取りました");
                        })))))))
                .then(lit("issue").then(arg("id", word()).then(arg("count", amount()).executes(run((c, p, id) -> {
                    economy().issue(id, str(c, "id"), count(c));
                    msg(p, "新株を市場に出しました");
                })))))
                .then(lit("dividend").then(arg("id", word()).then(arg("value", money()).executes(run((c, p, id) -> {
                    economy().dividend(id, str(c, "id"), num(c, "value"));
                    msg(p, "配当を支払いました");
                }))))));

        // ---- 株 ----
        d.register(lit("stock")
                .then(lit("list").executes(run((c, p, id) -> {
                    msg(p, "§e--- 株式市場 ---");
                    economy().companies.values().forEach(x -> msg(p, x.id + " " + x.name + " 株価" + f(x.price)
                            + x.currency + " 売り" + x.forSale + "株 会社現金" + f(x.cash)
                            + " あなた" + x.holders.getOrDefault(id, 0L) + "株"));
                })))
                .then(lit("buy").then(arg("id", word()).then(arg("count", amount()).executes(run((c, p, id) -> {
                    msg(p, "購入しました。支払額 " + f(economy().buyStock(id, str(c, "id"), count(c))));
                })))))
                .then(lit("sell").then(arg("id", word()).then(arg("count", amount()).executes(run((c, p, id) -> {
                    msg(p, "売却しました。受取額 " + f(economy().sellStock(id, str(c, "id"), count(c))));
                }))))));

        // ---- 市場 ----
        d.register(lit("market")
                .then(lit("sell").then(arg("code", word()).then(arg("value", money()).executes(run((c, p, id) ->
                        sell(p, str(c, "code"), num(c, "value"), null))))))
                .then(lit("sellco").then(arg("id", word()).then(arg("value", money()).executes(run((c, p, id) ->
                        sell(p, null, num(c, "value"), str(c, "id")))))))
                .then(lit("list").executes(run((c, p, id) -> list(p, 1)))
                        .then(arg("page", amount()).executes(run((c, p, id) ->
                                list(p, IntegerArgumentType.getInteger(c, "page"))))))
                .then(lit("buy").then(arg("number", amount()).executes(run((c, p, id) -> {
                    int n = IntegerArgumentType.getInteger(c, "number");
                    Economy.Listing l = economy().listings.get(n);
                    ItemStack stack = l == null ? ItemStack.EMPTY : decode(l.item);
                    if (l != null && stack.isEmpty()) throw new Economy.EconomyException("このアイテムは復元できません");
                    economy().buy(id, n);
                    give(p, stack);
                    msg(p, l.label + " を購入しました");
                    ServerPlayer seller = p.getServer().getPlayerList()
                            .getPlayer(java.util.UUID.fromString(l.seller));
                    if (seller != null) msg(seller, l.label + " が売れました");
                }))))
                .then(lit("cancel").then(arg("number", amount()).executes(run((c, p, id) -> {
                    int n = IntegerArgumentType.getInteger(c, "number");
                    Economy.Listing l = economy().listings.get(n);
                    ItemStack stack = l == null ? ItemStack.EMPTY : decode(l.item);
                    if (l != null && stack.isEmpty()) throw new Economy.EconomyException("このアイテムは復元できません");
                    economy().cancel(id, n);
                    give(p, stack);
                    msg(p, "出品を取り下げました");
                })))));

        // ---- 銀行 ----
        d.register(lit("bank")
                .then(lit("deposit").then(arg("count", amount()).executes(run((c, p, id) -> {
                    int n = (int) count(c);
                    if (p.getInventory().countItem(Items.EMERALD) < n)
                        throw new Economy.EconomyException("エメラルドが足りません");
                    p.getInventory().clearOrCountMatchingItems(s -> s.is(Items.EMERALD), n,
                            p.inventoryMenu.getCraftSlots());
                    msg(p, f(economy().depositEmeralds(id, n)) + "G を受け取りました");
                }))))
                .then(lit("withdraw").then(arg("count", IntegerArgumentType.integer(1, 2304)).executes(run((c, p, id) -> {
                    int n = (int) count(c);
                    double cost = economy().withdrawEmeralds(id, n);
                    for (int left = n; left > 0; left -= 64) give(p, new ItemStack(Items.EMERALD, Math.min(64, left)));
                    msg(p, f(cost) + "G を支払いました");
                })))));
    }

    /** 通貨と会社で共通の invite / join / kick / leave / members */
    private static void team(CommandDispatcher<CommandSourceStack> d, String root, String key,
                             Function<String, Economy.Org> find) {
        d.register(lit(root)
                .then(lit("invite").then(arg(key, word()).then(arg("player", EntityArgument.player())
                        .executes(run((c, p, id) -> {
                            ServerPlayer to = EntityArgument.getPlayer(c, "player");
                            economy().invite(find.apply(str(c, key)), id, to.getStringUUID());
                            msg(p, "招待しました");
                            msg(to, p.getGameProfile().getName() + " から共同運営の招待: /" + root + " join "
                                    + str(c, key));
                        })))))
                .then(lit("join").then(arg(key, word()).executes(run((c, p, id) -> {
                    economy().accept(find.apply(str(c, key)), id);
                    msg(p, "共同運営者になりました");
                }))))
                .then(lit("kick").then(arg(key, word()).then(arg("player", GameProfileArgument.gameProfile())
                        .executes(run((c, p, id) -> {
                            for (GameProfile g : GameProfileArgument.getGameProfiles(c, "player"))
                                economy().kick(find.apply(str(c, key)), id, g.getId().toString());
                            msg(p, "解任しました");
                        })))))
                .then(lit("leave").then(arg(key, word()).executes(run((c, p, id) -> {
                    economy().leave(find.apply(str(c, key)), id);
                    msg(p, "運営から抜けました");
                }))))
                .then(lit("members").then(arg(key, word()).executes(run((c, p, id) -> {
                    Economy.Org o = find.apply(str(c, key));
                    msg(p, "代表: " + name(p, o.owner()));
                    o.managers.forEach(m -> msg(p, "共同運営: " + name(p, m)));
                })))));
    }

    private static String name(ServerPlayer p, String uuid) {
        var cache = p.getServer().getProfileCache();
        if (cache == null) return uuid;
        return cache.get(UUID.fromString(uuid)).map(GameProfile::getName).orElse(uuid);
    }

    private static void sell(ServerPlayer p, String code, double price, String company) {
        ItemStack hand = p.getMainHandItem();
        if (hand.isEmpty()) throw new Economy.EconomyException("売りたい物を手に持ってください");
        String label = hand.getHoverName().getString() + " x" + hand.getCount();
        Economy.Listing l = economy().list(p.getStringUUID(), p.getGameProfile().getName(),
                hand.save(new CompoundTag()).toString(), label, code, price, company);
        p.getInventory().removeItem(hand);
        msg(p, "出品しました (番号 " + l.id + ")");
    }

    private static void list(ServerPlayer p, int page) {
        var all = economy().listings.values();
        msg(p, "§e--- 市場 " + page + "/" + Math.max(1, (all.size() + 7) / 8) + "ページ ---");
        all.stream().skip((page - 1L) * 8).limit(8).forEach(l -> msg(p, "#" + l.id + " " + l.label + " "
                + f(l.price) + l.currency + " 出品:" + (l.company == null ? l.sellerName : l.company)));
    }

    private static ItemStack decode(String s) {
        try {
            return ItemStack.of(TagParser.parseTag(s));
        } catch (CommandSyntaxException e) {
            return ItemStack.EMPTY;
        }
    }

    private static void give(ServerPlayer p, ItemStack stack) {
        p.getInventory().add(stack);
        if (!stack.isEmpty()) p.drop(stack, false); // 入りきらない分は足元に落とす
    }
}
