package emu.grasscutter.game.props.ItemUseAction;

import emu.grasscutter.game.props.ItemUseOp;

public final class ItemUseAddPhlogiston extends ItemUseInt {
    public ItemUseAddPhlogiston(String[] useParam) {
        super(useParam);
    }

    @Override
    public ItemUseOp getItemUseOp() {
        return ItemUseOp.ITEM_USE_ADD_PHLOGISTON;
    }

    @Override
    public boolean useItem(UseItemParams params) {
        if (this.i <= 0 || params.count <= 0 || !params.player.getTeamManager().isInNatlan()) {
            return false;
        }
        params.player.addPhlogistonValue((float) this.i * params.count);
        return true;
    }
}
