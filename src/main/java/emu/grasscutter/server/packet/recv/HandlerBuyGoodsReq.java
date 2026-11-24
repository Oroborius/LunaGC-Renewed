package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.shop.*;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.BuyGoodsReqOuterClass;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketBuyGoodsRsp;
import emu.grasscutter.utils.Utils;
import java.util.*;
import java.util.stream.Stream;

@Opcodes(PacketOpcodes.BuyGoodsReq)
public class HandlerBuyGoodsReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        BuyGoodsReqOuterClass.BuyGoodsReq buyGoodsReq =
                BuyGoodsReqOuterClass.BuyGoodsReq.parseFrom(payload);
        synchronized (session.getPlayer()) {
            purchase(session, buyGoodsReq);
        }
    }

    private void purchase(GameSession session, BuyGoodsReqOuterClass.BuyGoodsReq buyGoodsReq) {
        int count = buyGoodsReq.getBuyCount();
        if (count <= 0) {
            session.send(new PacketBuyGoodsRsp(Retcode.RET_SHOP_BATCH_BUY_COUNT_LIMIT));
            return;
        }

        List<ShopInfo> configShop =
                session.getServer().getShopSystem().getShopData().get(buyGoodsReq.getShopType());
        if (configShop == null) {
            session.send(new PacketBuyGoodsRsp(Retcode.RET_SVR_ERROR));
            return;
        }

        // Don't trust your users' input
        var player = session.getPlayer();
        List<Integer> targetShopGoodsId = List.of(buyGoodsReq.getGoods().getGoodsId());
        int currentTs = Utils.getCurrentSeconds();
        for (int goodsId : targetShopGoodsId) {
            Optional<ShopInfo> sg2 =
                    configShop.stream()
                            .filter(x -> x.getGoodsId() == goodsId && x.isAvailableAt(currentTs))
                            .findFirst();
            if (sg2.isEmpty()) {
                session.send(new PacketBuyGoodsRsp(Retcode.RET_SVR_ERROR));
                continue;
            }
            ShopInfo sg = sg2.get();

            int itemId = sg.getGoodsItem().getId();
            int itemCount = count * sg.getGoodsItem().getCount();
            var costumeData = GameData.getAvatarCostumeDataItemIdMap().get(itemId);

            // Costume shop rewards are entitlement items, not normal inventory materials.
            // Refuse a duplicate purchase before charging the player.
            if (costumeData != null && player.getCostumeList().contains(costumeData.getId())) {
                session.send(new PacketBuyGoodsRsp(Retcode.RET_SHOP_BATCH_BUY_COUNT_LIMIT));
                continue;
            }

            ShopLimit shopLimit = player.getGoodsLimit(sg.getGoodsId());
            int bought = shopLimit == null ? 0 : shopLimit.getBoughtInCurrentPeriod(currentTs);

            if (sg.getBuyLimit() != 0 && count > sg.getBuyLimit() - bought) {
                session.send(new PacketBuyGoodsRsp(Retcode.RET_SHOP_BATCH_BUY_COUNT_LIMIT));
                continue;
            }

            List<ItemParamData> costs =
                    new ArrayList<ItemParamData>(sg.getCostItemList()); // Can this even be null?
            costs.add(new ItemParamData(202, sg.getScoin()));
            costs.add(new ItemParamData(201, sg.getHcoin()));
            costs.add(new ItemParamData(203, sg.getMcoin()));
            if (!player.getInventory().payItems(costs, count)) {
                session.send(new PacketBuyGoodsRsp(Retcode.RET_SHOP_CONTENT_NOT_MATCH));
                continue;
            }

            if (costumeData != null) {
                player.addCostume(costumeData.getId());
            } else {
                GameItem item = new GameItem(itemId, itemCount);
                player.getInventory().addItem(item, ActionReason.Shop, true);
            }

            player.addShopLimit(
                    sg.getGoodsId(), count, ShopSystem.getShopNextRefreshTime(sg), currentTs);
            session.send(
                    new PacketBuyGoodsRsp(
                            buyGoodsReq.getShopType(),
                            player.getGoodsLimit(sg.getGoodsId()).getHasBoughtInPeriod(),
                            Stream.of(buyGoodsReq.getGoods())
                                    .filter(x -> x.getGoodsId() == goodsId)
                                    .findFirst()
                                    .get()));
        }

        player.save();
    }
}
