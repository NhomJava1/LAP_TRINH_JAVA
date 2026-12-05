module octapoint_move::octapoint {
    use sui::event;

    const E_INSUFFICIENT_BALANCE: u64 = 1;
    const E_SEQ_MISMATCH: u64 = 2;
    const E_INVALID_HASH_LENGTH: u64 = 3;
    const E_CAP_REVOKED: u64 = 4;
    const E_TENANT_MISMATCH: u64 = 5;
    const E_POLICY_INACTIVE: u64 = 6;
    const E_EXCEEDS_POLICY_LIMIT: u64 = 7;
    const E_INVALID_POLICY: u64 = 8;

    public struct AdminCap has key, store {
        id: UID,
    }

    public struct TenantCap has key, store {
        id: UID,
        tenant_id: vector<u8>,
        revoked: bool,
    }

    public struct TenantPolicy has key, store {
        id: UID,
        tenant_id: vector<u8>,
        earn_vnd_per_point: u64,
        redeem_value_vnd_per_point: u64,
        max_single_issue: u64,
        expiry_days: u64,
        silver_threshold: u64,
        gold_threshold: u64,
        silver_multiplier_bps: u64,
        gold_multiplier_bps: u64,
        version: u64,
        active: bool,
    }

    public struct Balance has key {
        id: UID,
        amount: u64,
    }

    public struct CreditAccount has key, store {
        id: UID,
        tenant_id: vector<u8>,
        customer_id: vector<u8>,
        balance: u64,
        seq: u64,
    }

    public struct SettlementEvent has copy, drop {
        event_id: vector<u8>,
        action: vector<u8>,
        amount: u64,
        seq: u64,
    }

    public struct LedgerAnchorEvent has copy, drop {
        batch_hash: vector<u8>,
        entry_count: u64,
        on_chain_balance: u64,
    }

    public struct TenantCapIssuedEvent has copy, drop {
        tenant_id: vector<u8>,
        recipient: address,
    }

    public struct TenantPolicyUpdatedEvent has copy, drop {
        tenant_id: vector<u8>,
        version: u64,
        active: bool,
    }

    fun init(ctx: &mut TxContext) {
        transfer::transfer(
            AdminCap { id: object::new(ctx) },
            tx_context::sender(ctx),
        );

        transfer::share_object(Balance {
            id: object::new(ctx),
            amount: 0,
        });
    }

    public fun issue(
        _: &AdminCap,
        balance: &mut Balance,
        amount: u64,
    ) {
        balance.amount = balance.amount + amount;
    }

    public fun redeem(
        _: &AdminCap,
        balance: &mut Balance,
        amount: u64,
    ) {
        assert!(balance.amount >= amount, E_INSUFFICIENT_BALANCE);
        balance.amount = balance.amount - amount;
    }

    public fun balance(balance: &Balance): u64 {
        balance.amount
    }

    public fun anchor_ledger_hash(
        _: &AdminCap,
        balance: &Balance,
        batch_hash: vector<u8>,
        entry_count: u64,
    ) {
        assert!(batch_hash.length() == 32 || batch_hash.length() == 64, E_INVALID_HASH_LENGTH);
        event::emit(LedgerAnchorEvent {
            batch_hash,
            entry_count,
            on_chain_balance: balance.amount,
        });
    }

    #[allow(lint(self_transfer))]
    public fun create_account(
        _: &AdminCap,
        tenant_id: vector<u8>,
        customer_id: vector<u8>,
        ctx: &mut TxContext,
    ) {
        let account = CreditAccount {
            id: object::new(ctx),
            tenant_id,
            customer_id,
            balance: 0,
            seq: 0,
        };
        transfer::transfer(account, tx_context::sender(ctx));
    }

    #[allow(lint(self_transfer))]
    public fun create_credit_account(
        _: &AdminCap,
        tenant_id: vector<u8>,
        customer_id: vector<u8>,
        initial_balance: u64,
        initial_seq: u64,
        ctx: &mut TxContext,
    ) {
        let account = CreditAccount {
            id: object::new(ctx),
            tenant_id,
            customer_id,
            balance: initial_balance,
            seq: initial_seq,
        };
        transfer::transfer(account, tx_context::sender(ctx));
    }

    public fun anchor_accounts_hash(
        _: &AdminCap,
        batch_hash: vector<u8>,
        entry_count: u64,
        total_balance: u64,
    ) {
        assert!(batch_hash.length() == 32 || batch_hash.length() == 64, E_INVALID_HASH_LENGTH);
        event::emit(LedgerAnchorEvent {
            batch_hash,
            entry_count,
            on_chain_balance: total_balance,
        });
    }

    public fun settle_issue(
        _: &AdminCap,
        account: &mut CreditAccount,
        amount: u64,
        expected_seq: u64,
        event_id: vector<u8>,
    ) {
        assert!(account.seq == expected_seq, E_SEQ_MISMATCH);
        account.balance = account.balance + amount;
        account.seq = expected_seq + 1;
        event::emit(SettlementEvent {
            event_id,
            action: b"ISSUE",
            amount,
            seq: expected_seq,
        });
    }

    public fun settle_redeem(
        _: &AdminCap,
        account: &mut CreditAccount,
        amount: u64,
        expected_seq: u64,
        event_id: vector<u8>,
    ) {
        assert!(account.seq == expected_seq, E_SEQ_MISMATCH);
        assert!(account.balance >= amount, E_INSUFFICIENT_BALANCE);
        account.balance = account.balance - amount;
        account.seq = expected_seq + 1;
        event::emit(SettlementEvent {
            event_id,
            action: b"REDEEM",
            amount,
            seq: expected_seq,
        });
    }

    public fun settle_expire(
        _: &AdminCap,
        account: &mut CreditAccount,
        amount: u64,
        expected_seq: u64,
        event_id: vector<u8>,
    ) {
        assert!(account.seq == expected_seq, E_SEQ_MISMATCH);
        assert!(account.balance >= amount, E_INSUFFICIENT_BALANCE);
        account.balance = account.balance - amount;
        account.seq = expected_seq + 1;
        event::emit(SettlementEvent {
            event_id,
            action: b"EXPIRE",
            amount,
            seq: expected_seq,
        });
    }

    public fun account_balance(account: &CreditAccount): u64 {
        account.balance
    }

    public fun account_seq(account: &CreditAccount): u64 {
        account.seq
    }

    public fun create_tenant_cap(
        _: &AdminCap,
        tenant_id: vector<u8>,
        recipient: address,
        ctx: &mut TxContext,
    ) {
        assert!(!tenant_id.is_empty(), E_INVALID_POLICY);
        let cap = TenantCap {
            id: object::new(ctx),
            tenant_id,
            revoked: false,
        };
        event::emit(TenantCapIssuedEvent {
            tenant_id: cap.tenant_id,
            recipient,
        });
        transfer::transfer(cap, recipient);
    }

    public fun revoke_tenant_cap(
        _: &AdminCap,
        cap: &mut TenantCap,
    ) {
        cap.revoked = true;
    }

    #[allow(lint(self_transfer))]
    public fun create_tenant_policy(
        _: &AdminCap,
        tenant_id: vector<u8>,
        earn_vnd_per_point: u64,
        redeem_value_vnd_per_point: u64,
        max_single_issue: u64,
        expiry_days: u64,
        silver_threshold: u64,
        gold_threshold: u64,
        silver_multiplier_bps: u64,
        gold_multiplier_bps: u64,
        ctx: &mut TxContext,
    ) {
        validate_policy_params(
            &tenant_id,
            earn_vnd_per_point,
            redeem_value_vnd_per_point,
            expiry_days,
            silver_threshold,
            gold_threshold,
            silver_multiplier_bps,
            gold_multiplier_bps,
        );
        let policy = TenantPolicy {
            id: object::new(ctx),
            tenant_id,
            earn_vnd_per_point,
            redeem_value_vnd_per_point,
            max_single_issue,
            expiry_days,
            silver_threshold,
            gold_threshold,
            silver_multiplier_bps,
            gold_multiplier_bps,
            version: 1,
            active: true,
        };
        event::emit(TenantPolicyUpdatedEvent {
            tenant_id: policy.tenant_id,
            version: policy.version,
            active: policy.active,
        });
        transfer::transfer(policy, tx_context::sender(ctx));
    }

    public fun update_tenant_policy(
        cap: &TenantCap,
        policy: &mut TenantPolicy,
        earn_vnd_per_point: u64,
        redeem_value_vnd_per_point: u64,
        max_single_issue: u64,
        expiry_days: u64,
        silver_threshold: u64,
        gold_threshold: u64,
        silver_multiplier_bps: u64,
        gold_multiplier_bps: u64,
        active: bool,
    ) {
        assert!(!cap.revoked, E_CAP_REVOKED);
        assert!(cap.tenant_id == policy.tenant_id, E_TENANT_MISMATCH);
        validate_policy_params(
            &policy.tenant_id,
            earn_vnd_per_point,
            redeem_value_vnd_per_point,
            expiry_days,
            silver_threshold,
            gold_threshold,
            silver_multiplier_bps,
            gold_multiplier_bps,
        );
        policy.earn_vnd_per_point = earn_vnd_per_point;
        policy.redeem_value_vnd_per_point = redeem_value_vnd_per_point;
        policy.max_single_issue = max_single_issue;
        policy.expiry_days = expiry_days;
        policy.silver_threshold = silver_threshold;
        policy.gold_threshold = gold_threshold;
        policy.silver_multiplier_bps = silver_multiplier_bps;
        policy.gold_multiplier_bps = gold_multiplier_bps;
        policy.version = policy.version + 1;
        policy.active = active;
        event::emit(TenantPolicyUpdatedEvent {
            tenant_id: policy.tenant_id,
            version: policy.version,
            active: policy.active,
        });
    }

    public fun settle_issue_with_policy(
        cap: &TenantCap,
        policy: &TenantPolicy,
        account: &mut CreditAccount,
        amount: u64,
        expected_seq: u64,
        event_id: vector<u8>,
    ) {
        assert_policy_authorized(cap, policy, account);
        if (policy.max_single_issue > 0) {
            assert!(amount <= policy.max_single_issue, E_EXCEEDS_POLICY_LIMIT);
        };
        assert!(account.seq == expected_seq, E_SEQ_MISMATCH);
        account.balance = account.balance + amount;
        account.seq = expected_seq + 1;
        event::emit(SettlementEvent {
            event_id,
            action: b"ISSUE",
            amount,
            seq: expected_seq,
        });
    }

    public fun settle_redeem_with_policy(
        cap: &TenantCap,
        policy: &TenantPolicy,
        account: &mut CreditAccount,
        amount: u64,
        expected_seq: u64,
        event_id: vector<u8>,
    ) {
        assert_policy_authorized(cap, policy, account);
        assert!(account.seq == expected_seq, E_SEQ_MISMATCH);
        assert!(account.balance >= amount, E_INSUFFICIENT_BALANCE);
        account.balance = account.balance - amount;
        account.seq = expected_seq + 1;
        event::emit(SettlementEvent {
            event_id,
            action: b"REDEEM",
            amount,
            seq: expected_seq,
        });
    }

    public fun settle_expire_with_policy(
        cap: &TenantCap,
        policy: &TenantPolicy,
        account: &mut CreditAccount,
        amount: u64,
        expected_seq: u64,
        event_id: vector<u8>,
    ) {
        assert_policy_authorized(cap, policy, account);
        assert!(account.seq == expected_seq, E_SEQ_MISMATCH);
        assert!(account.balance >= amount, E_INSUFFICIENT_BALANCE);
        account.balance = account.balance - amount;
        account.seq = expected_seq + 1;
        event::emit(SettlementEvent {
            event_id,
            action: b"EXPIRE",
            amount,
            seq: expected_seq,
        });
    }

    public fun policy_version(policy: &TenantPolicy): u64 {
        policy.version
    }

    public fun policy_active(policy: &TenantPolicy): bool {
        policy.active
    }

    public fun cap_revoked(cap: &TenantCap): bool {
        cap.revoked
    }

    fun assert_policy_authorized(cap: &TenantCap, policy: &TenantPolicy, account: &CreditAccount) {
        assert!(!cap.revoked, E_CAP_REVOKED);
        assert!(policy.active, E_POLICY_INACTIVE);
        assert!(cap.tenant_id == policy.tenant_id, E_TENANT_MISMATCH);
        assert!(policy.tenant_id == account.tenant_id, E_TENANT_MISMATCH);
    }

    fun validate_policy_params(
        tenant_id: &vector<u8>,
        earn_vnd_per_point: u64,
        redeem_value_vnd_per_point: u64,
        expiry_days: u64,
        silver_threshold: u64,
        gold_threshold: u64,
        silver_multiplier_bps: u64,
        gold_multiplier_bps: u64,
    ) {
        assert!(!tenant_id.is_empty(), E_INVALID_POLICY);
        assert!(earn_vnd_per_point > 0 && redeem_value_vnd_per_point > 0 && expiry_days > 0, E_INVALID_POLICY);
        assert!(gold_threshold >= silver_threshold, E_INVALID_POLICY);
        assert!(silver_multiplier_bps >= 10000 && gold_multiplier_bps >= silver_multiplier_bps, E_INVALID_POLICY);
    }

    #[test_only]
    public fun create_balance_for_testing(ctx: &mut TxContext): Balance {
        Balance {
            id: object::new(ctx),
            amount: 0,
        }
    }

    #[test_only]
    public fun create_admin_cap_for_testing(ctx: &mut TxContext): AdminCap {
        AdminCap {
            id: object::new(ctx),
        }
    }

    #[test_only]
    public fun create_credit_account_for_testing(
        tenant_id: vector<u8>,
        customer_id: vector<u8>,
        ctx: &mut TxContext,
    ): CreditAccount {
        CreditAccount {
            id: object::new(ctx),
            tenant_id,
            customer_id,
            balance: 0,
            seq: 0,
        }
    }

    #[test_only]
    public fun create_credit_account_with_state_for_testing(
        tenant_id: vector<u8>,
        customer_id: vector<u8>,
        balance: u64,
        seq: u64,
        ctx: &mut TxContext,
    ): CreditAccount {
        CreditAccount {
            id: object::new(ctx),
            tenant_id,
            customer_id,
            balance,
            seq,
        }
    }

    #[test_only]
    public fun destroy_balance_for_testing(balance: Balance) {
        let Balance { id, amount: _ } = balance;
        object::delete(id);
    }

    #[test_only]
    public fun destroy_admin_cap_for_testing(cap: AdminCap) {
        let AdminCap { id } = cap;
        object::delete(id);
    }

    #[test_only]
    public fun destroy_credit_account_for_testing(account: CreditAccount) {
        let CreditAccount { id, tenant_id: _, customer_id: _, balance: _, seq: _ } = account;
        object::delete(id);
    }

    #[test_only]
    public fun create_tenant_cap_for_testing(tenant_id: vector<u8>, ctx: &mut TxContext): TenantCap {
        TenantCap {
            id: object::new(ctx),
            tenant_id,
            revoked: false,
        }
    }

    #[test_only]
    public fun create_tenant_policy_for_testing(
        tenant_id: vector<u8>,
        max_single_issue: u64,
        active: bool,
        ctx: &mut TxContext,
    ): TenantPolicy {
        TenantPolicy {
            id: object::new(ctx),
            tenant_id,
            earn_vnd_per_point: 1000,
            redeem_value_vnd_per_point: 10,
            max_single_issue,
            expiry_days: 365,
            silver_threshold: 500,
            gold_threshold: 2000,
            silver_multiplier_bps: 12000,
            gold_multiplier_bps: 15000,
            version: 1,
            active,
        }
    }

    #[test_only]
    public fun destroy_tenant_cap_for_testing(cap: TenantCap) {
        let TenantCap { id, tenant_id: _, revoked: _ } = cap;
        object::delete(id);
    }

    #[test_only]
    public fun destroy_tenant_policy_for_testing(policy: TenantPolicy) {
        let TenantPolicy {
            id,
            tenant_id: _,
            earn_vnd_per_point: _,
            redeem_value_vnd_per_point: _,
            max_single_issue: _,
            expiry_days: _,
            silver_threshold: _,
            gold_threshold: _,
            silver_multiplier_bps: _,
            gold_multiplier_bps: _,
            version: _,
            active: _,
        } = policy;
        object::delete(id);
    }
}
