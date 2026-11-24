package emu.grasscutter.server.packet.send;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.shop.*;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.*;
import emu.grasscutter.net.proto.ShopGoodsOuterClass.ShopGoods;
import emu.grasscutter.net.proto.ShopOuterClass.Shop;
import emu.grasscutter.utils.Utils;
import java.util.*;
import java.util.stream.Collectors;

public class PacketGetShopRsp extends BasePacket {
    public PacketGetShopRsp(Player player, int shopType) {
        super(PacketOpcodes.GetShopRsp);

        Shop.Builder shop =
                Shop.newBuilder()
                        .setShopType(shopType)
                        .setCityId(1) // mock
                        .setCityReputationLevel(10); // mock

        ShopSystem manager = Grasscutter.getGameServer().getShopSystem();
        if (manager.getShopData().get(shopType) != null) {
            List<ShopInfo> list = manager.getShopData().get(shopType);
            List<ShopGoods> goodsList = new ArrayList<>();

            int now = Utils.getCurrentSeconds();
            for (ShopInfo info : list) {
                if (!info.isAvailableAt(now)) continue;

                ShopGoods.Builder goods =
                        ShopGoods.newBuilder()
                                .setGoodsId(info.getGoodsId())
                                .setGoodsItem(
                                        ItemParamOuterClass.ItemParam.newBuilder()
                                                .setItemId(info.getGoodsItem().getId())
                                                .setCount(info.getGoodsItem().getCount())
                                                .build())
                                .setScoin(info.getScoin())
                                .setHcoin(info.getHcoin())
                                .setBeginTime(info.getBeginTime())
                                .setEndTime(info.getEndTime())
                                .setMinLevel(info.getMinLevel())
                                .setMaxLevel(info.getMaxLevel())
                                .setMcoin(info.getMcoin());

                if (info.getCostItemList() != null) {
                    goods.addAllCostItemList(
                            info.getCostItemList().stream()
                                    .map(x ->
                                            ItemParamOuterClass.ItemParam.newBuilder()
                                                    .setItemId(x.getId())
                                                    .setCount(x.getCount())
                                                    .build())
                                    .collect(Collectors.toList()));
                }

                // pre_goods_id_list is unnamed in the 7.0 ShopGoods, so it is not sent.

                ShopLimit limit = player.getGoodsLimit(info.getGoodsId());
                goods.setBoughtNum(limit == null ? 0 : limit.getBoughtInCurrentPeriod(now));
                goods.setNextRefreshTime(limit == null || limit.isPeriodExpired(now)
                        ? ShopSystem.getShopNextRefreshTime(info)
                        : limit.getNextRefreshTime());

                goodsList.add(goods.build());
            }

            shop.addAllGoodsList(goodsList);
        }

        this.setData(GetShopRspOuterClass.GetShopRsp.newBuilder().setShop(shop).build());
    }
}
