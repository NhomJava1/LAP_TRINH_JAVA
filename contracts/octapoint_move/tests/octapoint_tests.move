#[test_only]
module octapoint_move::octapoint_tests {
    use sui::test_scenario;
    use octapoint_move::octapoint;

    #[test]
    fun test_issue_increases_balance() {
        let mut scenario = test_scenario::begin(@0xA);

        {
            let mut balance = octapoint::create_balance_for_testing(
                test_scenario::ctx(&mut scenario),
            );
            let admin_cap = octapoint::create_admin_cap_for_testing(
                test_scenario::ctx(&mut scenario),
            );

            octapoint::issue(&admin_cap, &mut balance, 100);
            octapoint::issue(&admin_cap, &mut balance, 25);
            assert!(octapoint::balance(&balance) == 125, 0);

            octapoint::redeem(&admin_cap, &mut balance, 30);
            assert!(octapoint::balance(&balance) == 95, 1);

            octapoint::destroy_balance_for_testing(balance);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };

        test_scenario::end(scenario);
    }

    #[test]
    fun test_credit_account_issue_redeem_sequence() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let admin_cap = octapoint::create_admin_cap_for_testing(ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::settle_issue(&admin_cap, &mut acc, 100, 0, b"evt_1");
            assert!(octapoint::account_balance(&acc) == 100, 0);
            assert!(octapoint::account_seq(&acc) == 1, 1);

            octapoint::settle_redeem(&admin_cap, &mut acc, 30, 1, b"evt_2");
            assert!(octapoint::account_balance(&acc) == 70, 2);
            assert!(octapoint::account_seq(&acc) == 2, 3);

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    fun test_credit_account_expiry_debits_balance_and_advances_sequence() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let admin_cap = octapoint::create_admin_cap_for_testing(ctx);
            let mut acc = octapoint::create_credit_account_with_state_for_testing(
                b"ten_1", b"C1", 100, 4, ctx,
            );

            octapoint::settle_expire(&admin_cap, &mut acc, 25, 4, b"evt_expire_1");
            assert!(octapoint::account_balance(&acc) == 75, 0);
            assert!(octapoint::account_seq(&acc) == 5, 1);

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = 2, location = octapoint)]
    fun test_rejects_sequence_mismatch_replay() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let admin_cap = octapoint::create_admin_cap_for_testing(ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::settle_issue(&admin_cap, &mut acc, 100, 0, b"evt_1");
            octapoint::settle_issue(&admin_cap, &mut acc, 100, 0, b"evt_1_dup");

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = 1, location = octapoint)]
    fun test_rejects_insufficient_balance_redeem() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let admin_cap = octapoint::create_admin_cap_for_testing(ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::settle_issue(&admin_cap, &mut acc, 50, 0, b"evt_1");
            octapoint::settle_redeem(&admin_cap, &mut acc, 100, 1, b"evt_2");

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    fun test_anchor_ledger_hash_succeeds() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut balance = octapoint::create_balance_for_testing(ctx);
            let admin_cap = octapoint::create_admin_cap_for_testing(ctx);

            octapoint::issue(&admin_cap, &mut balance, 200);
            let hash_32 = x"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
            octapoint::anchor_ledger_hash(&admin_cap, &balance, hash_32, 5);

            octapoint::destroy_balance_for_testing(balance);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = 3, location = octapoint)]
    fun test_anchor_ledger_hash_rejects_invalid_length() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let balance = octapoint::create_balance_for_testing(ctx);
            let admin_cap = octapoint::create_admin_cap_for_testing(ctx);

            octapoint::anchor_ledger_hash(&admin_cap, &balance, b"short", 1);

            octapoint::destroy_balance_for_testing(balance);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    fun test_tenant_cap_and_policy_settlement_and_update() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let cap = octapoint::create_tenant_cap_for_testing(b"ten_1", ctx);
            let mut policy = octapoint::create_tenant_policy_for_testing(b"ten_1", 500, true, ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::settle_issue_with_policy(&cap, &policy, &mut acc, 200, 0, b"evt_p1");
            assert!(octapoint::account_balance(&acc) == 200, 0);
            assert!(octapoint::account_seq(&acc) == 1, 1);

            octapoint::settle_redeem_with_policy(&cap, &policy, &mut acc, 50, 1, b"evt_p2");
            assert!(octapoint::account_balance(&acc) == 150, 2);

            octapoint::settle_expire_with_policy(&cap, &policy, &mut acc, 25, 2, b"evt_p3");
            assert!(octapoint::account_balance(&acc) == 125, 3);
            assert!(octapoint::account_seq(&acc) == 3, 4);

            octapoint::update_tenant_policy(
                &cap, &mut policy, 500, 20, 1000, 180, 400, 1500, 12500, 16000, true,
            );
            assert!(octapoint::policy_version(&policy) == 2, 5);
            assert!(octapoint::policy_active(&policy), 6);

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_tenant_policy_for_testing(policy);
            octapoint::destroy_tenant_cap_for_testing(cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = 5, location = octapoint)]
    fun test_policy_rejects_cross_tenant_cap() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let other_cap = octapoint::create_tenant_cap_for_testing(b"ten_other", ctx);
            let policy = octapoint::create_tenant_policy_for_testing(b"ten_1", 500, true, ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::settle_issue_with_policy(&other_cap, &policy, &mut acc, 100, 0, b"evt_cross");

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_tenant_policy_for_testing(policy);
            octapoint::destroy_tenant_cap_for_testing(other_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = 4, location = octapoint)]
    fun test_policy_rejects_revoked_cap() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let admin_cap = octapoint::create_admin_cap_for_testing(ctx);
            let mut cap = octapoint::create_tenant_cap_for_testing(b"ten_1", ctx);
            let policy = octapoint::create_tenant_policy_for_testing(b"ten_1", 500, true, ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::revoke_tenant_cap(&admin_cap, &mut cap);
            assert!(octapoint::cap_revoked(&cap), 0);
            octapoint::settle_issue_with_policy(&cap, &policy, &mut acc, 100, 0, b"evt_revoked");

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_tenant_policy_for_testing(policy);
            octapoint::destroy_tenant_cap_for_testing(cap);
            octapoint::destroy_admin_cap_for_testing(admin_cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = 7, location = octapoint)]
    fun test_policy_rejects_issue_exceeding_max_single_issue() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let cap = octapoint::create_tenant_cap_for_testing(b"ten_1", ctx);
            let policy = octapoint::create_tenant_policy_for_testing(b"ten_1", 500, true, ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::settle_issue_with_policy(&cap, &policy, &mut acc, 501, 0, b"evt_over");

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_tenant_policy_for_testing(policy);
            octapoint::destroy_tenant_cap_for_testing(cap);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = 6, location = octapoint)]
    fun test_policy_rejects_inactive_policy() {
        let mut scenario = test_scenario::begin(@0xA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let cap = octapoint::create_tenant_cap_for_testing(b"ten_1", ctx);
            let policy = octapoint::create_tenant_policy_for_testing(b"ten_1", 500, false, ctx);
            let mut acc = octapoint::create_credit_account_for_testing(b"ten_1", b"C1", ctx);

            octapoint::settle_issue_with_policy(&cap, &policy, &mut acc, 100, 0, b"evt_inactive");

            octapoint::destroy_credit_account_for_testing(acc);
            octapoint::destroy_tenant_policy_for_testing(policy);
            octapoint::destroy_tenant_cap_for_testing(cap);
        };
        test_scenario::end(scenario);
    }
}
