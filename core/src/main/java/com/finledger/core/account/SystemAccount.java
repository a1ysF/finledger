package com.finledger.core.account;

import java.util.UUID;

/**
 * The single System Account: the bank's door that all money enters and leaves through.
 * Created once by the Flyway migration V4__seed_system_account.sql with this fixed ID,
 * so the code can find it without searching.
 */
public final class SystemAccount {

    public static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private SystemAccount() {
    }
}
