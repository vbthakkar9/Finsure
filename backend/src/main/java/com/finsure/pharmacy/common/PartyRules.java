package com.finsure.pharmacy.common;

import com.finsure.common.exception.BusinessException;
import com.finsure.common.validation.IndianTaxIds;

import static com.finsure.pharmacy.common.MasterDataSupport.text;

/** Validation shared by customers and suppliers. */
public final class PartyRules {

    public static final String MOBILE = "^$|^[6-9][0-9]{9}$";
    public static final String STATE_CODE = "^$|^[0-9]{2}$";
    public static final String PINCODE = "^$|^[1-9][0-9]{5}$";
    public static final String STATUS = "^(ACTIVE|INACTIVE)$";

    private PartyRules() {
    }

    /** The normalized GSTIN (with a valid check digit), or null when none was given. */
    public static String gstin(String value) {
        String gstin = IndianTaxIds.normalize(text(value));
        if (gstin == null) {
            return null;
        }
        if (!IndianTaxIds.isValidGstin(gstin)) {
            throw BusinessException.badRequest("INVALID_GSTIN", "gstin", "Invalid GSTIN " + gstin);
        }
        return gstin;
    }

    /** A party with a GSTIN is located in the GSTIN's state; a different state is refused. */
    public static String stateCode(String requested, String gstin) {
        String state = text(requested);
        if (gstin == null) {
            return state;
        }
        String gstState = IndianTaxIds.stateCodeOf(gstin);
        if (state != null && !state.equals(gstState)) {
            throw BusinessException.badRequest("STATE_GSTIN_MISMATCH", "stateCode",
                    "The state must match the GSTIN's state (" + gstState + ")");
        }
        return gstState;
    }

    /** Copies the shared contact, GSTIN and address fields onto the entity. */
    public static void applyCommon(PartyEntity party, String name, String mobile, String email, String gstin,
                                   String drugLicenseNo, String addressLine1, String addressLine2, String city,
                                   String stateCode, String pincode) {
        party.setName(name.trim());
        party.setMobile(text(mobile));
        party.setEmail(text(email));
        party.setGstin(gstin);
        party.setDrugLicenseNo(text(drugLicenseNo));
        party.setAddressLine1(text(addressLine1));
        party.setAddressLine2(text(addressLine2));
        party.setCity(text(city));
        party.setStateCode(stateCode(stateCode, gstin));
        party.setPincode(text(pincode));
    }
}
