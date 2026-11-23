package emu.grasscutter.game.props.ItemUseAction;

import emu.grasscutter.game.props.ItemUseOp;

public class ItemUseAddCurHp extends ItemUseInt {
    private final String icon;

    public ItemUseAddCurHp(String[] useParam) {
        super(useParam);
        this.icon = useParam[1];
    }

    @Override
    public ItemUseOp getItemUseOp() {
        return ItemUseOp.ITEM_USE_ADD_CUR_HP;
    }

    @Override
    public boolean useItem(UseItemParams params) {
        if (params.targetAvatar == null || this.i <= 0 || params.count <= 0) {
            return false;
        }
        var target = params.targetAvatar.getAsEntity();
        if (!target.isAlive()) {
            return false;
        }

        target.heal((float) params.count * this.i);
        return true;
    }
}
