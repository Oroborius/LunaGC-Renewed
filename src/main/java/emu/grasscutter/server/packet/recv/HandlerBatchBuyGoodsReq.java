package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.game.home.HomeScene;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.shop.ShopInfo;
import emu.grasscutter.game.shop.ShopSystem;
import emu.grasscutter.game.shop.ShopType;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.BatchBuyGoodsReqOuterClass.BatchBuyGoodsReq;
import emu.grasscutter.net.proto.BatchBuyGoodsRspOuterClass.BatchBuyGoodsRsp;
import emu.grasscutter.net.proto.ShopPurchaseOuterClass.ShopPurchase;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.utils.Utils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.*;

@Opcodes(PacketOpcodes.BatchBuyGoodsReq)
public class HandlerBatchBuyGoodsReq extends PacketHandler {
    private record Purchase(ShopPurchase request, ShopInfo goods, int count, int itemCount) {}

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var request = BatchBuyGoodsReq.parseFrom(payload);
        var response = BatchBuyGoodsRsp.newBuilder().setShopType(request.getShopType());
        var player = session.getPlayer();

        synchronized (player) {
            response.setRetcode(purchase(session, request, response));
        }

        var packet = new BasePacket(PacketOpcodes.BatchBuyGoodsRsp);
        packet.setData(response);
        session.send(packet);
    }

    private int purchase(GameSession session, BatchBuyGoodsReq request, BatchBuyGoodsRsp.Builder response) {
        var player = session.getPlayer();
        if (request.getShopType() != ShopType.SHOP_TYPE_HOME.shopTypeId
                || !(player.getScene() instanceof HomeScene scene)
                || scene.getWorld().getHost() != player) {
            return RET_SHOP_NOT_OPEN_VALUE;
        }
        var shop = session.getServer().getShopSystem().getShopData().get(request.getShopType());
        if (shop == null || request.getPurchaseListCount() == 0) {
            return RET_SHOP_CONTENT_NOT_MATCH_VALUE;
        }

        var purchases = new ArrayList<Purchase>();
        var usedGoods = new HashSet<Integer>();
        var costs = new LinkedHashMap<Integer, Integer>();
        int now = Utils.getCurrentSeconds();
        try {
            for (var line : request.getPurchaseListList()) {
                int goodsId = line.getGoods().getGoodsId();
                int count = line.getBuyCount();
                if (count <= 0 || !usedGoods.add(goodsId)) {
                    return RET_SHOP_BATCH_BUY_COUNT_LIMIT_VALUE;
                }
                var goods = shop.stream().filter(row -> row.getGoodsId() == goodsId).findFirst().orElse(null);
                if (goods == null || now < goods.getBeginTime() || now > goods.getEndTime()
                        || !GameData.getItemDataMap().containsKey(goods.getGoodsItem().getId())) {
                    return RET_SHOP_CONTENT_NOT_MATCH_VALUE;
                }
                if (player.getHome().getLevel() < goods.getRequiredHomeLevel()) {
                    return RET_SHOP_NOT_OPEN_VALUE;
                }
                var limit = player.getGoodsLimit(goodsId);
                int bought = limit == null || limit.getNextRefreshTime() < now ? 0 : limit.getHasBoughtInPeriod();
                if (goods.getBuyLimit() != 0 && count > goods.getBuyLimit() - bought) {
                    return RET_SHOP_BATCH_BUY_COUNT_LIMIT_VALUE;
                }

                addCost(costs, 202, goods.getScoin(), count);
                addCost(costs, 201, goods.getHcoin(), count);
                addCost(costs, 203, goods.getMcoin(), count);
                for (var cost : goods.getCostItemList() == null ? List.<ItemParamData>of() : goods.getCostItemList()) {
                    addCost(costs, cost.getId(), cost.getCount(), count);
                }
                purchases.add(new Purchase(line, goods, count, Math.multiplyExact(count, goods.getGoodsItem().getCount())));
            }
        } catch (ArithmeticException overflow) {
            return RET_SHOP_BATCH_BUY_COUNT_LIMIT_VALUE;
        }

        var totalCost = costs.entrySet().stream().map(cost -> new ItemParamData(cost.getKey(), cost.getValue())).toList();
        if (!player.getInventory().payItems(totalCost)) {
            return RET_SHOP_CONTENT_NOT_MATCH_VALUE;
        }

        for (var purchase : purchases) {
            var goods = purchase.goods();
            var limit = player.getGoodsLimit(goods.getGoodsId());
            if (limit != null && limit.getNextRefreshTime() < now) {
                limit.setHasBoughtInPeriod(0);
            }
            player.addShopLimit(goods.getGoodsId(), purchase.count(), ShopSystem.getShopNextRefreshTime(goods));
            limit = player.getGoodsLimit(goods.getGoodsId());
            player.getInventory().addItem(new GameItem(goods.getGoodsItem().getId(), purchase.itemCount()), ActionReason.Shop, true);
            var updated = purchase.request().getGoods().toBuilder()
                    .setBoughtNum(limit.getHasBoughtInPeriod())
                    .setNextRefreshTime(limit.getNextRefreshTime());
            response.addPurchaseList(purchase.request());
            response.addGoodsList(updated);
        }
        return RET_SUCC_VALUE;
    }

    private static void addCost(Map<Integer, Integer> costs, int id, int perUnit, int quantity) {
        if (perUnit > 0) {
            costs.merge(id, Math.multiplyExact(perUnit, quantity), Math::addExact);
        }
    }
}
