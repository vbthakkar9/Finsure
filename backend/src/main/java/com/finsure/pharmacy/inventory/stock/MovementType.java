package com.finsure.pharmacy.inventory.stock;

/** Kinds of stock movement. PURCHASE, PURCHASE_RETURN, SALE and SALE_RETURN are posted by later phases. */
public enum MovementType {
    OPENING(true),
    ADJUSTMENT_IN(false),
    ADJUSTMENT_OUT(false),
    DAMAGE_WRITE_OFF(false),
    EXPIRY_WRITE_OFF(false),
    COUNT_GAIN(false),
    COUNT_LOSS(false),
    TRANSFER_OUT(false),
    TRANSFER_IN(true),
    PURCHASE(true),
    PURCHASE_RETURN(false),
    SALE(false),
    SALE_RETURN(false);

    private final boolean receipt;

    MovementType(boolean receipt) {
        this.receipt = receipt;
    }

    /** A receipt adds to the batch's received quantity and may not bring in expired stock. */
    public boolean isReceipt() {
        return receipt;
    }
}
