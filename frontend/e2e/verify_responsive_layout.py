"""Automated multi-viewport browser & DOM verification for OctaPoint Frontend (SPEC §5.2)."""

from __future__ import annotations

import argparse
import json
import os
import socket
import subprocess
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

from playwright.sync_api import Browser, BrowserContext, Page, Route, sync_playwright

FRONTEND_DIR = Path(__file__).resolve().parent.parent

VIEWPORTS: list[tuple[int, int]] = [
    (375, 812),
    (768, 1024),
    (1024, 768),
    (1440, 900),
]

PUBLIC_AUTH_ROUTES = [
    "/",
    "/login",
    "/register",
    "/onboarding/google",
    "/c/highlands-demo",
]

MERCHANT_ROUTES = [
    "/merchant",
    "/merchant/analytics",
    "/merchant/history",
    "/merchant/transactions",
    "/merchant/rewards",
    "/merchant/api-keys",
    "/merchant/rule-config",
    "/merchant/campaigns",
    "/merchant/billing",
    "/merchant/audit",
    "/merchant/offline",
    "/merchant/settings",
]

ADMIN_ROUTES = [
    "/admin",
    "/admin/tenants",
    "/admin/settlements",
    "/admin/reconciliation",
    "/admin/anchors",
    "/admin/anomalies",
    "/admin/analytics",
    "/admin/monitoring",
    "/admin/billing",
    "/admin/modules",
    "/admin/audit-logs",
]

ALL_ROUTES = PUBLIC_AUTH_ROUTES + MERCHANT_ROUTES + ADMIN_ROUTES

REPRESENTATIVE_SCREENSHOT_ROUTES = {
    "/",
    "/login",
    "/onboarding/google",
    "/merchant",
    "/merchant/analytics",
    "/merchant/history",
    "/merchant/rewards",
    "/merchant/api-keys",
    "/merchant/rule-config",
    "/merchant/campaigns",
    "/merchant/offline",
    "/merchant/settings",
    "/admin",
    "/admin/tenants",
    "/admin/reconciliation",
    "/admin/anomalies",
    "/admin/analytics",
    "/admin/modules",
    "/admin/audit-logs",
}

MERCHANT_AUTH_STATE = {
    "state": {
        "token": "mock-merchant-jwt",
        "role": "MERCHANT",
        "email": "owner@highlands-demo.vn",
        "name": "Nguyễn Minh Hoàng",
        "tenantId": "tenant_01HZX9ABCD123456",
        "tenantName": "Highlands Coffee Demo",
        "tenantStatus": "APPROVED",
    },
    "version": 0,
}

MERCHANT_PENDING_AUTH_STATE = {
    "state": {
        "token": "mock-merchant-pending-jwt",
        "role": "MERCHANT",
        "email": "pending-owner@highlands-demo.vn",
        "name": "Trần Bảo Anh",
        "tenantId": "tenant_01HZX9PENDING999",
        "tenantName": "Highlands Pending Store",
        "tenantStatus": "PENDING",
    },
    "version": 0,
}

STAFF_AUTH_STATE = {
    "state": {
        "token": "mock-staff-jwt",
        "role": "STAFF",
        "email": "cashier.quangtrung@highlands-demo.vn",
        "name": "Nhân viên Quầy 1",
        "tenantId": "tenant_01HZX9ABCD123456",
        "tenantName": "Highlands Coffee Demo",
        "tenantStatus": "APPROVED",
    },
    "version": 0,
}

ADMIN_AUTH_STATE = {
    "state": {
        "token": "mock-admin-jwt",
        "role": "ADMIN",
        "email": "admin@octapoint.io",
        "name": "System Admin",
        "tenantId": None,
        "tenantName": None,
        "tenantStatus": None,
    },
    "version": 0,
}

GOOGLE_ONBOARDING_STATE = {
    "onboardingToken": "tok_demo_123",
    "provider": "GOOGLE",
    "email": "founder@demo.vn",
    "name": "Founder Demo",
    "zkLoginAddress": "0x8f9c2a4b6d8e0f1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a",
}


@dataclass
class MockConfig:
    oidc_configured: bool = True
    login_fail: bool = False
    tx_mode: str = "success"  # "success" | "held" | "error_500"
    tenant_status: str = "APPROVED"


def build_mock_payloads(cfg: MockConfig) -> dict[str, Any]:
    long_digest = "7b9f2c4e8a1d3f5b6c9e0a2d4f6b8c1e3a5d7f9b0c2e4a6d8f1b3c5e7a9d0b2c"
    long_sha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    long_walrus = "walrus_blob_8k9m2p4q7r1t5v8x0z3b6n9m2q5w8e1r4t7y0u3i6o9p"
    long_zk = "0x8f9c2a4b6d8e0f1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a"

    account_diffs = [
        {
            "tenantId": "tenant_01HZX9ABCD123456",
            "customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001",
            "dbBalance": 12450,
            "chainBalance": 12450,
            "dbSeq": 42,
            "chainSeq": 42,
            "status": "MATCHED",
        },
        {
            "tenantId": "tenant_01HZX9ABCD123456",
            "customerId": "CUST-AUDIT-MISMATCH-2026-0002",
            "dbBalance": 8900,
            "chainBalance": 8750,
            "dbSeq": 19,
            "chainSeq": 18,
            "status": "MISMATCH",
        },
    ]

    tenants = [
        {
            "id": "tenant_01HZX9ABCD123456",
            "name": "Highlands Coffee Vietnam Flagship",
            "email": "owner@highlands-demo.vn",
            "phone": "0901234567",
            "status": "APPROVED",
            "gasQuotaMist": 10_000_000_000,
            "gasUsedMist": 2_450_000_000,
            "subscriptionPlan": "GROWTH",
            "createdAt": "2026-10-01T08:00:00Z",
        },
        {
            "id": "tenant_01HZX9PENDING999",
            "name": "Phúc Long Heritage Tea & Bakery",
            "email": "pending@phuclong-demo.vn",
            "phone": "0912345678",
            "status": "PENDING",
            "gasQuotaMist": 5_000_000_000,
            "gasUsedMist": 0,
            "subscriptionPlan": "STARTER",
            "createdAt": "2026-12-08T10:15:00Z",
        },
        {
            "id": "tenant_01HZX9SUSPEND777",
            "name": "Cộng Cà Phê Demo Suspended Branch",
            "email": "ops@congcaphe-demo.vn",
            "phone": "0988777666",
            "status": "SUSPENDED",
            "gasQuotaMist": 1_000_000_000,
            "gasUsedMist": 1_000_000_000,
            "subscriptionPlan": "STARTER",
            "createdAt": "2026-09-12T04:30:00Z",
        },
    ]

    anomalies = [
        {
            "id": "anom_01JXYZOPEN987654321",
            "tenantId": "tenant_01HZX9ABCD123456",
            "customerId": "CUST-HIGH-VELOCITY-998877",
            "transactionId": "tx_held_01JXYZ9988776655",
            "ruleCode": "HIGH_SINGLE_ISSUE_THRESHOLD",
            "severity": "HIGH",
            "description": "Giao dịch cấp 8.500 điểm vượt ngưỡng an toàn 500 điểm/lần tại quầy POS-Q1-HCM.",
            "status": "OPEN",
            "version": 1,
            "reviewedBy": None,
            "reviewedAt": None,
            "reviewReason": None,
            "createdAt": "2026-12-09T14:20:00Z",
        },
        {
            "id": "anom_01JXYZREL123456789",
            "tenantId": "tenant_01HZX9ABCD123456",
            "customerId": "CUST-CORPORATE-BULK-0042",
            "transactionId": "tx_rel_01JXYZ1122334455",
            "ruleCode": "HIGH_FREQUENCY_BURST",
            "severity": "MEDIUM",
            "description": "12 giao dịch liên tiếp trong 60 giây từ chiến dịch đối tác doanh nghiệp.",
            "status": "RELEASED",
            "version": 2,
            "reviewedBy": "owner@highlands-demo.vn",
            "reviewedAt": "2026-12-09T11:05:00Z",
            "reviewReason": "Đã xác thực hóa đơn B2B hợp lệ",
            "createdAt": "2026-12-09T10:55:00Z",
        },
    ]

    settlements = [
        {
            "id": "evt_settled_01JXYZ0001",
            "tenantId": "tenant_01HZX9ABCD123456",
            "customerId": "CUST-VIP-2026-0001",
            "transactionId": "tx_01JXYZ0001_SETTLED",
            "eventType": "CREDIT_ISSUED",
            "status": "SETTLED",
            "settlementMode": "LIVE_SUI",
            "chainSeq": 42,
            "gasUsedMist": 1_240_000,
            "txDigest": long_digest,
            "retryCount": 0,
            "lastError": None,
            "createdAt": "2026-12-09T12:00:00Z",
            "settledAt": "2026-12-09T12:00:04Z",
        },
        {
            "id": "evt_failed_01JXYZ0002",
            "tenantId": "tenant_01HZX9ABCD123456",
            "customerId": "CUST-VIP-2026-0002",
            "transactionId": "tx_01JXYZ0002_FAILED",
            "eventType": "CREDIT_REDEEMED",
            "status": "FAILED",
            "settlementMode": "LIVE_SUI",
            "chainSeq": 43,
            "gasUsedMist": 0,
            "txDigest": None,
            "retryCount": 3,
            "lastError": "Sui RPC timeout while waiting for checkpoint finality on validator quorum",
            "createdAt": "2026-12-09T13:15:00Z",
            "settledAt": None,
        },
        {
            "id": "evt_paused_01JXYZ0003",
            "tenantId": "tenant_01HZX9SUSPEND777",
            "customerId": "CUST-0003",
            "transactionId": "tx_01JXYZ0003_PAUSED",
            "eventType": "CREDIT_ISSUED",
            "status": "PAUSED_GAS_QUOTA",
            "settlementMode": "LIVE_SUI",
            "chainSeq": 18,
            "gasUsedMist": 0,
            "txDigest": None,
            "retryCount": 1,
            "lastError": "TENANT_GAS_QUOTA_EXCEEDED: used 1000000000 / quota 1000000000 MIST",
            "createdAt": "2026-12-09T14:00:00Z",
            "settledAt": None,
        },
    ]

    anchors = [
        {
            "id": "anchor_01JXYZ_REAL_001",
            "entryCount": 148,
            "batchSha256Hash": long_sha,
            "suiTxDigest": long_digest,
            "walrusBlobId": long_walrus,
            "status": "ANCHORED",
            "createdAt": "2026-12-09T15:00:00Z",
        },
        {
            "id": "anchor_01JXYZ_LOCAL_002",
            "entryCount": 64,
            "batchSha256Hash": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
            "suiTxDigest": "mock_anchor_digest_local_dev_002",
            "walrusBlobId": None,
            "status": "PENDING",
            "createdAt": "2026-12-09T16:10:00Z",
        },
    ]

    reconcile_reports = [
        {
            "id": "rec_01JXYZ_SCOPED_001",
            "scopeTenantId": "tenant_01HZX9ABCD123456",
            "packageId": "0x1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef",
            "network": "testnet",
            "matchedAccounts": 1,
            "mismatchedAccounts": 1,
            "accountDiffs": json.dumps(account_diffs),
            "dbSettledIssuePoints": 250000,
            "dbSettledRedeemPoints": 48500,
            "dbSettledExpiredPoints": 1200,
            "chainBalanceValue": 200150,
            "deltaPoints": 150,
            "status": "MISMATCH",
            "details": "Phát hiện 1 tài khoản lệch sequence/balance giữa PostgreSQL ledger và Sui Move CreditAccount.",
            "createdAt": "2026-12-09T16:30:00Z",
        }
    ]

    campaigns = [
        {
            "id": "camp_active_01JXYZ",
            "name": "Tích điểm x2 Cuối tuần Flagship",
            "status": "ACTIVE",
            "startsAt": "2026-12-01T00:00:00Z",
            "endsAt": "2026-12-31T23:59:00Z",
            "totalBudgetPoints": 500000,
            "usedBudgetPoints": 142500,
            "remainingBudgetPoints": 357500,
            "perCustomerCapPoints": 2000,
            "perTransactionCapPoints": 500,
            "multiplier": 2.0,
            "audienceCustomerIds": ["CUST-VIP-2026-0001", "CUST-VIP-2026-0002"],
        },
        {
            "id": "camp_scheduled_02JXYZ",
            "name": "Ưu đãi Thành viên Vàng Tết 2027",
            "status": "SCHEDULED",
            "startsAt": "2027-01-15T00:00:00Z",
            "endsAt": "2027-02-15T23:59:00Z",
            "totalBudgetPoints": 1000000,
            "usedBudgetPoints": 0,
            "remainingBudgetPoints": 1000000,
            "perCustomerCapPoints": 5000,
            "perTransactionCapPoints": 1000,
            "multiplier": 1.5,
            "audienceCustomerIds": [],
        },
        {
            "id": "camp_draft_03JXYZ",
            "name": "Khuyến mãi Khai trương Chi nhánh Thủ Đức",
            "status": "DRAFT",
            "startsAt": "2027-03-01T00:00:00Z",
            "endsAt": "2027-03-10T23:59:00Z",
            "totalBudgetPoints": 200000,
            "usedBudgetPoints": 0,
            "remainingBudgetPoints": 200000,
            "perCustomerCapPoints": 1000,
            "perTransactionCapPoints": 250,
            "multiplier": 1.25,
            "audienceCustomerIds": ["CUST-THUDUC-01"],
        },
    ]

    modules = [
        {
            "tenantId": "tenant_01HZX9ABCD123456",
            "tenantName": "Highlands Coffee Vietnam Flagship",
            "moduleCode": "ONCHAIN_POLICY",
            "displayName": "Chính sách On-chain Sui Move",
            "description": "Đồng bộ quy tắc tích điểm và hạn mức lên Sui Move Policy Object.",
            "category": "BLOCKCHAIN",
            "version": "1.2.0",
            "status": "DEPLOYED",
            "suiCapObjectId": "0xcap01abcdef1234567890abcdef1234567890",
            "suiPolicyObjectId": "0xpol99abcdef1234567890abcdef1234567890",
            "requestedBy": "owner@highlands-demo.vn",
            "approvedBy": "admin@octapoint.io",
            "deployedAt": "2026-11-15T09:00:00Z",
        },
        {
            "tenantId": "tenant_01HZX9ABCD123456",
            "tenantName": "Highlands Coffee Vietnam Flagship",
            "moduleCode": "OFFLINE_POS_SYNC",
            "displayName": "Đồng bộ POS Offline Kiosk",
            "description": "Cho phép quầy POS phát hành snapshot ký số và đối soát batch khi mất mạng.",
            "category": "POS",
            "version": "1.0.4",
            "status": "REQUESTED",
            "suiCapObjectId": None,
            "suiPolicyObjectId": None,
            "requestedBy": "owner@highlands-demo.vn",
            "approvedBy": None,
            "deployedAt": None,
        },
    ]

    return {
        "/api/portal/auth/oidc/status": {
            "provider": "GOOGLE",
            "configured": cfg.oidc_configured,
            "googleConfigured": cfg.oidc_configured,
            "enokiConfigured": cfg.oidc_configured,
        },
        "/api/portal/dashboard": {
            "tenant": {
                "id": "tenant_01HZX9ABCD123456",
                "name": "Highlands Coffee Vietnam Flagship",
                "email": "owner@highlands-demo.vn",
                "status": cfg.tenant_status,
            },
            "rule": {
                "earnVndPerPoint": 1000,
                "redeemValueVndPerPoint": 100,
            },
            "stats": {
                "circulatingPoints": 1248500,
                "totalCustomers": 4820,
                "totalIssuedPoints": 2840000,
                "totalRedeemedPoints": 1591500,
                "pendingSettlements": 14,
                "settledSettlements": 19240,
                "failedSettlements": 2,
                "settlementMode": "LIVE_SUI",
            },
            "activeApiKeys": 3,
        },
        "/api/portal/analytics": {
            "totalTransactions": 19256,
            "issueTransactions": 13410,
            "redeemTransactions": 5846,
            "totalIssuedPoints": 2840000,
            "totalRedeemedPoints": 1591500,
            "totalExpiredPoints": 12400,
            "redemptionRatePercent": 56.04,
            "daily": [
                {"date": "2026-12-03", "issuedPoints": 120000, "redeemedPoints": 64000, "expiredPoints": 500, "transactionCount": 820, "redemptionVelocityPercent": 53.3},
                {"date": "2026-12-04", "issuedPoints": 145000, "redeemedPoints": 72000, "expiredPoints": 400, "transactionCount": 910, "redemptionVelocityPercent": 49.7},
                {"date": "2026-12-05", "issuedPoints": 168000, "redeemedPoints": 98000, "expiredPoints": 600, "transactionCount": 1040, "redemptionVelocityPercent": 58.3},
                {"date": "2026-12-06", "issuedPoints": 192000, "redeemedPoints": 110000, "expiredPoints": 300, "transactionCount": 1190, "redemptionVelocityPercent": 57.3},
            ],
            "topCustomers": [
                {"customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001", "balance": 128450, "lifetimeEarnedPoints": 420000},
                {"customerId": "CUST-GOLD-ENTERPRISE-2026-0002", "balance": 84200, "lifetimeEarnedPoints": 265000},
                {"customerId": "CUST-SILVER-MEMBER-2026-0003", "balance": 32100, "lifetimeEarnedPoints": 98000},
            ],
        },
        "/api/portal/anomalies": anomalies,
        "/api/portal/transactions/page": {
            "items": [
                {
                    "transactionId": "tx_01JXYZ998877665544332211",
                    "eventId": "evt_01JXYZ9988776655",
                    "customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001",
                    "type": "ISSUE",
                    "points": 1250,
                    "amountVnd": 1250000,
                    "orderId": "ORD-HCM-20261209-00881",
                    "appliedTier": "GOLD",
                    "expiresAt": "2027-12-09T23:59:59Z",
                    "chainSeq": 42,
                    "settlementStatus": "SETTLED",
                    "settlementMode": "LIVE_SUI",
                    "txDigest": long_digest,
                    "lastError": None,
                    "createdAt": "2026-12-09T14:30:00Z",
                    "settledAt": "2026-12-09T14:30:03Z",
                },
                {
                    "transactionId": "tx_01JXYZ887766554433221100",
                    "eventId": "evt_01JXYZ8877665544",
                    "customerId": "CUST-GOLD-ENTERPRISE-2026-0002",
                    "type": "REDEEM",
                    "points": 500,
                    "amountVnd": None,
                    "orderId": "ORD-HN-20261209-00912",
                    "appliedTier": "SILVER",
                    "expiresAt": None,
                    "chainSeq": 19,
                    "settlementStatus": "FAILED",
                    "settlementMode": "LIVE_SUI",
                    "txDigest": None,
                    "lastError": "RPC finality timeout on Sui testnet node",
                    "createdAt": "2026-12-09T15:05:00Z",
                    "settledAt": None,
                },
            ],
            "page": 0,
            "size": 20,
            "totalElements": 2,
            "totalPages": 2,
            "hasNext": True,
        },
        "/api/portal/customers": [
            {"customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001", "balance": 128450, "chainSeq": 42, "createdAt": "2026-06-01T08:00:00Z"},
            {"customerId": "CUST-GOLD-ENTERPRISE-2026-0002", "balance": 84200, "chainSeq": 19, "createdAt": "2026-07-12T09:30:00Z"},
        ],
        "/api/portal/api-keys": [
            {
                "id": "key_01JXYZ_POS_MAIN",
                "apiKey": "op_live_pk_highlands_pos_quangtrung_0192837465",
                "name": "POS Quầy Trung Tâm Q1",
                "status": "ACTIVE",
                "scopes": "ISSUE,REDEEM,READ",
                "createdAt": "2026-10-12T08:00:00Z",
                "revokedAt": None,
            },
            {
                "id": "key_02JXYZ_MCP_READ",
                "apiKey": "op_live_pk_mcp_assistant_readonly_5647382910",
                "name": "MCP AI Assistant Read-Only",
                "status": "REVOKED",
                "scopes": "READ",
                "createdAt": "2026-09-20T10:00:00Z",
                "revokedAt": "2026-11-01T12:00:00Z",
            },
        ],
        "/api/portal/rules": {
            "id": "rule_01JXYZ",
            "tenantId": "tenant_01HZX9ABCD123456",
            "earnVndPerPoint": 1000,
            "redeemValueVndPerPoint": 100,
            "pointExpiryDays": 365,
            "silverThresholdPoints": 500,
            "goldThresholdPoints": 2000,
            "silverMultiplier": 1.2,
            "goldMultiplier": 1.5,
            "highSingleIssueThreshold": 500,
            "highFrequencyLimitPerMin": 10,
            "autoHoldEnabled": True,
            "ruleVersion": 4,
            "updatedAt": "2026-12-08T09:30:00Z",
        },
        "/api/portal/branding": {
            "tenantId": "tenant_01HZX9ABCD123456",
            "name": "Highlands Coffee Demo",
            "slug": "highlands-demo",
            "brandColor": "#087f70",
            "logoUrl": "",
            "publicUrl": "/c/highlands-demo",
        },
        "/api/portal/rewards": [
            {
                "id": "rew_01JXYZ_ESPRESSO",
                "tenantId": "tenant_01HZX9ABCD123456",
                "title": "Ly Phin Sữa Đá Miễn Phí",
                "description": "Đổi ngay tại quầy hoặc mang đi, áp dụng mọi kích cỡ M.",
                "pointsCost": 150,
                "imageUrl": None,
                "stockTotal": 50,
                "stockRemaining": 24,
                "voucherExpiryDays": 30,
                "active": True,
                "createdAt": "2026-12-01T08:00:00Z",
                "updatedAt": "2026-12-09T09:00:00Z",
            },
            {
                "id": "rew_02JXYZ_CAKE",
                "tenantId": "tenant_01HZX9ABCD123456",
                "title": "Bánh Mousse Matcha",
                "description": "Áp dụng tại toàn bộ chi nhánh khu vực TP.HCM.",
                "pointsCost": 300,
                "imageUrl": None,
                "stockTotal": 20,
                "stockRemaining": 8,
                "voucherExpiryDays": 14,
                "active": True,
                "createdAt": "2026-12-03T10:00:00Z",
                "updatedAt": "2026-12-09T09:00:00Z",
            },
        ],
        "/api/public/c/highlands-demo": {
            "tenant": {
                "id": "tenant_01HZX9ABCD123456",
                "name": "Highlands Coffee Demo",
                "slug": "highlands-demo",
                "brandColor": "#087f70",
                "logoUrl": None,
            },
            "rules": {
                "earnVndPerPoint": 1000,
                "redeemValueVndPerPoint": 100,
                "pointExpiryDays": 365,
                "silverThresholdPoints": 500,
                "goldThresholdPoints": 2000,
                "silverMultiplier": 1.2,
                "goldMultiplier": 1.5,
            },
            "rewards": [
                {
                    "id": "rew_01JXYZ_ESPRESSO",
                    "tenantId": "tenant_01HZX9ABCD123456",
                    "title": "Ly Phin Sữa Đá Miễn Phí",
                    "description": "Đổi ngay tại quầy hoặc mang đi.",
                    "pointsCost": 150,
                    "imageUrl": None,
                    "stockTotal": 50,
                    "stockRemaining": 24,
                    "voucherExpiryDays": 30,
                    "active": True,
                    "createdAt": "2026-12-01T08:00:00Z",
                    "updatedAt": "2026-12-09T09:00:00Z",
                }
            ],
        },
        "/api/customer/wallet": {
            "customer": {
                "accountId": "cacc_demo_01",
                "customerId": "+84901234567",
                "phone": "+84901234567",
                "displayName": "Minh Nguyễn",
            },
            "tenant": {
                "id": "tenant_01HZX9ABCD123456",
                "name": "Highlands Coffee Demo",
                "slug": "highlands-demo",
                "brandColor": "#087f70",
                "logoUrl": None,
            },
            "balance": 650,
            "spendableBalance": 650,
            "lifetimeEarnedPoints": 850,
            "tier": "SILVER",
            "nextTier": "GOLD",
            "pointsToNextTier": 1150,
            "progressPercent": 23,
            "rules": {
                "earnVndPerPoint": 1000,
                "redeemValueVndPerPoint": 100,
                "pointExpiryDays": 365,
                "silverThresholdPoints": 500,
                "goldThresholdPoints": 2000,
                "silverMultiplier": 1.2,
                "goldMultiplier": 1.5,
            },
        },
        "/api/customer/rewards": [
            {
                "id": "rew_01JXYZ_ESPRESSO",
                "tenantId": "tenant_01HZX9ABCD123456",
                "title": "Ly Phin Sữa Đá Miễn Phí",
                "description": "Đổi ngay tại quầy hoặc mang đi.",
                "pointsCost": 150,
                "imageUrl": None,
                "stockTotal": 50,
                "stockRemaining": 24,
                "voucherExpiryDays": 30,
                "active": True,
                "createdAt": "2026-12-01T08:00:00Z",
                "updatedAt": "2026-12-09T09:00:00Z",
            }
        ],
        "/api/customer/vouchers": [
            {
                "id": "vch_demo_01",
                "rewardId": "rew_01JXYZ_ESPRESSO",
                "rewardTitle": "Ly Phin Sữa Đá Miễn Phí",
                "code": "OP-DEMO-9088",
                "pointsSpent": 150,
                "status": "ACTIVE",
                "expiresAt": "2027-01-15T23:59:59Z",
                "redeemedAt": None,
                "createdAt": "2026-12-09T10:00:00Z",
            }
        ],
        "/api/customer/transactions": [
            {
                "transactionId": "tx_demo_cust_1",
                "type": "ISSUE",
                "points": 150,
                "amountVnd": 150000,
                "orderId": "ORD-DEMO-01",
                "appliedTier": "SILVER",
                "expiresAt": "2027-12-09T23:59:59Z",
                "createdAt": "2026-12-09T10:00:00Z",
            }
        ],
        "/api/portal/rules/versions": [
            {"id": "rv_4", "ruleVersion": 4, "earnVndPerPoint": 1000, "redeemValueVndPerPoint": 100, "pointExpiryDays": 365, "autoHoldEnabled": True, "changedBy": "owner@highlands-demo.vn", "createdAt": "2026-12-08T09:30:00Z"},
            {"id": "rv_3", "ruleVersion": 3, "earnVndPerPoint": 1000, "redeemValueVndPerPoint": 80, "pointExpiryDays": 180, "autoHoldEnabled": False, "changedBy": "owner@highlands-demo.vn", "createdAt": "2026-11-15T14:20:00Z"},
        ],
        "/api/portal/modules": modules,
        "/api/portal/campaigns": campaigns,
        "/api/portal/billing": {
            "plan": "GROWTH",
            "gasQuotaMist": 10_000_000_000,
            "gasUsedMist": 2_450_000_000,
            "monthlyTransactions": 19256,
            "baseFeeVnd": 1_500_000,
            "usageFeeVnd": 385_000,
            "totalInvoiceVnd": 1_885_000,
            "invoicePeriod": "2026-12",
            "billingMode": "STRIPE",
            "stripeBilling": {
                "provider": "STRIPE",
                "subscriptionPlan": "GROWTH",
                "subscriptionStatus": "ACTIVE",
                "pendingPlan": None,
                "checkoutSessionId": None,
                "checkoutUrl": None,
                "currentPeriodStart": "2026-12-01T00:00:00Z",
                "currentPeriodEnd": "2026-12-31T23:59:59Z",
                "cancelAtPeriodEnd": False,
                "latestInvoiceId": "in_1QxDemoInvoice20261201",
                "invoices": [
                    {
                        "invoiceId": "in_1QxDemoInvoice20261201",
                        "status": "PAID",
                        "currency": "usd",
                        "amountDueMinor": 7900,
                        "amountPaidMinor": 7900,
                        "periodStart": "2026-12-01T00:00:00Z",
                        "periodEnd": "2026-12-31T23:59:59Z",
                        "hostedInvoiceUrl": "https://invoice.stripe.com/i/acct_demo/test_invoice_01",
                        "createdAt": "2026-12-01T00:05:00Z",
                    }
                ],
                "payments": [
                    {
                        "paymentIntentId": "pi_3QxDemoPayment20261201",
                        "invoiceId": "in_1QxDemoInvoice20261201",
                        "status": "SUCCEEDED",
                        "currency": "usd",
                        "amountMinor": 7900,
                        "failureCode": None,
                        "createdAt": "2026-12-01T00:05:10Z",
                    }
                ],
            },
        },
        "/api/portal/audit-evidence": [
            {
                "id": "bundle_01JXYZ_EVIDENCE_20261209",
                "tenantId": "tenant_01HZX9ABCD123456",
                "periodStart": "2026-12-01T00:00:00Z",
                "periodEnd": "2026-12-09T12:00:00Z",
                "entryCount": 482,
                "manifestSha256": long_sha,
                "suiTxDigest": long_digest,
                "walrusBlobId": long_walrus,
                "encryptionAlgorithm": "AES-256-GCM",
                "encryptionMode": "SEAL_HYBRID",
                "sealPolicyId": "0xsealpolicy1234567890abcdef",
                "status": "ANCHORED",
                "createdBy": "owner@highlands-demo.vn",
                "createdAt": "2026-12-09T12:05:00Z",
                "expiresAt": "2027-12-09T12:05:00Z",
            }
        ],
        "/api/portal/offline/snapshots": [
            {
                "snapshotId": "snap_01JXYZ_POS01_ACTIVE",
                "customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001",
                "deviceId": "POS-TERMINAL-QUANGTRUNG-01",
                "spendableBalance": 128450,
                "offlineSpendCap": 500,
                "version": 3,
                "asOf": "2026-12-09T14:00:00Z",
                "expiresAt": "2027-12-31T23:59:59Z",
                "signatureHex": long_sha,
            }
        ],
        "/api/portal/offline/batches": [
            {
                "batchId": "batch_01JXYZ_SYNC_001",
                "deviceId": "POS-TERMINAL-QUANGTRUNG-01",
                "snapshotId": "snap_01JXYZ_POS01_ACTIVE",
                "submittedCount": 5,
                "acceptedCount": 4,
                "rejectedCount": 0,
                "conflictCount": 1,
                "createdAt": "2026-12-09T15:10:00Z",
            }
        ],
        "/api/portal/offline/conflicts": [
            {
                "id": "conf_01JXYZ_001",
                "operationId": "op_offline_pos01_998877",
                "idempotencyKey": "idem_offline_pos01_998877",
                "operationType": "REDEEM",
                "customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001",
                "status": "CONFLICT",
                "reasonCode": "STALE_SNAPSHOT_VERSION_EXCEEDED_CAP",
                "createdAt": "2026-12-09T15:10:02Z",
            }
        ],
        "/api/portal/webhook": {
            "webhookUrl": "https://pos-gateway.highlands-demo.vn/webhooks/octapoint/events",
            "hasSecret": True,
        },
        "/api/portal/webhook/deliveries": [
            {
                "id": "del_01JXYZ_001",
                "eventId": "evt_01JXYZ9988776655",
                "targetUrl": "https://pos-gateway.highlands-demo.vn/webhooks/octapoint/events",
                "status": "DELIVERED",
                "attemptCount": 1,
                "lastHttpStatus": 200,
                "lastError": None,
                "createdAt": "2026-12-09T14:30:05Z",
            },
            {
                "id": "del_01JXYZ_002",
                "eventId": "evt_01JXYZ8877665544",
                "targetUrl": "https://pos-gateway.highlands-demo.vn/webhooks/octapoint/events",
                "status": "FAILED",
                "attemptCount": 4,
                "lastHttpStatus": 502,
                "lastError": "Upstream POS gateway returned 502 Bad Gateway",
                "createdAt": "2026-12-09T15:05:10Z",
            },
        ],
        "/api/portal/staff": [
            {
                "id": "staff_01JXYZ_001",
                "name": "Nguyễn Thị Thu Hà",
                "email": "cashier.quangtrung@highlands-demo.vn",
                "role": "STAFF",
                "createdAt": "2026-10-15T08:00:00Z",
            }
        ],
        "/api/portal/identities": [
            {
                "id": "idlink_google_01",
                "provider": "GOOGLE",
                "email": "owner.zklogin@highlands-demo.vn",
                "suiZkLoginAddress": long_zk,
                "linkedAt": "2026-11-01T08:00:00Z",
                "lastLoginAt": "2026-12-09T14:00:00Z",
            }
        ],
        "/api/admin/dashboard": {
            "totalTenants": 24,
            "pendingTenants": 3,
            "approvedTenants": 19,
            "rejectedTenants": 1,
            "suspendedTenants": 1,
            "totalTransactions": 148200,
            "pendingSettlements": 18,
            "settledSettlements": 147920,
            "failedSettlements": 4,
            "pausedGasSettlements": 2,
            "settlementMode": "LIVE_SUI",
        },
        "/api/admin/metrics-summary": {
            "creditsIssuedCount": 98420,
            "creditsRedeemedCount": 49780,
            "hmacRejectedCount": 12,
            "settlementSettledCount": 147920,
            "settlementFailedCount": 4,
            "anomaliesDetectedCount": 7,
        },
        "/api/admin/reconcile/reports": reconcile_reports,
        "/api/admin/anchors": anchors,
        "/api/admin/settlements": settlements,
        "/api/admin/tenants": tenants,
        "/api/admin/anomalies": anomalies,
        "/api/admin/analytics": {
            "activeMerchantsCount": 19,
            "totalTransactions": 148200,
            "issueTransactions": 98420,
            "redeemTransactions": 49780,
            "totalIssuedPoints": 18450000,
            "totalRedeemedPoints": 9240000,
            "totalExpiredPoints": 142000,
            "redemptionRatePercent": 50.08,
            "daily": [
                {"date": "2026-12-06", "issuedPoints": 840000, "redeemedPoints": 410000, "expiredPoints": 5000, "transactionCount": 4200, "redemptionVelocityPercent": 48.8},
                {"date": "2026-12-07", "issuedPoints": 920000, "redeemedPoints": 485000, "expiredPoints": 4200, "transactionCount": 4650, "redemptionVelocityPercent": 52.7},
                {"date": "2026-12-08", "issuedPoints": 1050000, "redeemedPoints": 530000, "expiredPoints": 3800, "transactionCount": 5120, "redemptionVelocityPercent": 50.5},
            ],
            "topCustomers": [
                {"customerId": "CUST-GLOBAL-WHALE-2026-0001", "balance": 642000, "lifetimeEarnedPoints": 1420000},
                {"customerId": "CUST-PARTNER-CORP-2026-0002", "balance": 380000, "lifetimeEarnedPoints": 920000},
            ],
        },
        "/api/admin/billing/overview": {
            "provider": "STRIPE",
            "collectedRevenueByCurrencyMinor": {"usd": 248900, "vnd": 45000000},
            "succeededPaymentsCount": 42,
            "failedPaymentsCount": 2,
            "totalSubscribedAccounts": 19,
            "subscriptionStatusCounts": {"ACTIVE": 17, "PAST_DUE": 2},
            "invoiceCountsByStatus": {"PAID": 40, "OPEN": 2},
        },
        "/api/admin/billing/tenants": [
            {
                "tenantId": "tenant_01HZX9ABCD123456",
                "tenantName": "Highlands Coffee Vietnam Flagship",
                "tenantStatus": "APPROVED",
                "plan": "GROWTH",
                "subscriptionStatus": "ACTIVE",
                "latestInvoiceId": "in_1QxDemoInvoice20261201",
                "currentPeriodEnd": "2026-12-31T23:59:59Z",
                "collectedAmountMinor": 7900,
                "currency": "usd",
            },
            {
                "tenantId": "tenant_01HZX9PENDING999",
                "tenantName": "Phúc Long Heritage Tea & Bakery",
                "tenantStatus": "PENDING",
                "plan": "STARTER",
                "subscriptionStatus": "TRIALING",
                "latestInvoiceId": None,
                "currentPeriodEnd": "2026-12-22T23:59:59Z",
                "collectedAmountMinor": 0,
                "currency": "usd",
            },
        ],
        "/api/admin/monitoring/overview": {
            "gateway": {
                "windowSeconds": 60,
                "requestCount": 18420,
                "tps": 307.0,
                "errorRatePercent": 0.12,
                "p50Ms": 14,
                "p95Ms": 48,
                "p99Ms": 92,
            },
            "settlement": {
                "pendingCount": 18,
                "settledCount": 147920,
                "failedCount": 4,
                "pausedGasQuotaCount": 2,
                "oldestPendingAgeSeconds": 11,
            },
            "treasury": {
                "status": "AVAILABLE",
                "stale": False,
                "network": "testnet",
                "packageId": "0x1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef",
                "signerAddress": long_zk,
                "suiBalanceMist": 84_250_000_000,
                "enokiConfigured": True,
                "sponsorProvider": "ENOKI",
                "error": None,
            },
            "counters": {
                "credits.issued": 98420,
                "credits.redeemed": 49780,
                "settlement.settled": 147920,
                "hmac.rejected": 12,
            },
            "lastUpdatedAt": "2026-12-09T16:40:00Z",
        },
        "/api/admin/modules": modules,
        "/api/admin/rbac/matrix": {
            "tenantId": "tenant_01HZX9ABCD123456",
            "roles": ["ADMIN", "MERCHANT", "STAFF"],
            "permissions": [
                "TRANSACTION_ISSUE",
                "TRANSACTION_REDEEM",
                "API_KEY_MANAGE",
                "CAMPAIGN_WRITE",
                "AUDIT_VIEW",
            ],
            "matrix": {
                "ADMIN": {"TRANSACTION_ISSUE": True, "TRANSACTION_REDEEM": True, "API_KEY_MANAGE": True, "CAMPAIGN_WRITE": True, "AUDIT_VIEW": True},
                "MERCHANT": {"TRANSACTION_ISSUE": True, "TRANSACTION_REDEEM": True, "API_KEY_MANAGE": True, "CAMPAIGN_WRITE": True, "AUDIT_VIEW": True},
                "STAFF": {"TRANSACTION_ISSUE": False, "TRANSACTION_REDEEM": False, "API_KEY_MANAGE": False, "CAMPAIGN_WRITE": False, "AUDIT_VIEW": True},
            },
        },
        "/api/admin/audit-logs": [
            {
                "id": "audit_01JXYZ_001",
                "tenantId": "tenant_01HZX9ABCD123456",
                "actor": "owner@highlands-demo.vn",
                "actorRole": "MERCHANT",
                "action": "API_KEY_CREATED",
                "targetType": "API_KEY",
                "targetId": "key_01JXYZ_POS_MAIN",
                "result": "SUCCESS",
                "details": "Created POS Quầy Trung Tâm Q1 with scopes ISSUE,REDEEM,READ",
                "correlationId": "corr-99887766-5544-3322-1100",
                "createdAt": "2026-12-09T10:00:00Z",
            },
            {
                "id": "audit_01JXYZ_002",
                "tenantId": "tenant_01HZX9ABCD123456",
                "actor": "pos-client",
                "actorRole": "HMAC_CLIENT",
                "action": "HMAC_SIGNATURE_REJECTED",
                "targetType": "TRANSACTION",
                "targetId": "ORD-REPLAY-991",
                "result": "REJECTED",
                "details": "Invalid X-OP-Signature header or expired timestamp window (>300s)",
                "correlationId": "corr-11223344-5566-7788-9900",
                "createdAt": "2026-12-09T14:12:00Z",
            },
        ],
    }


def install_api_routes(context: BrowserContext, cfg: MockConfig) -> None:
    def handle_route(route: Route) -> None:
        req = route.request
        url = urlparse(req.url)
        path = url.path
        method = req.method.upper()
        payloads = build_mock_payloads(cfg)

        if path == "/api/portal/events/stream":
            route.fulfill(
                status=200,
                content_type="text/event-stream",
                headers={"Cache-Control": "no-cache"},
                body=": keepalive\n\n",
            )
            return

        if path == "/api/portal/auth/login" and method == "POST":
            if cfg.login_fail:
                route.fulfill(
                    status=401,
                    content_type="application/json",
                    body=json.dumps({"code": "INVALID_CREDENTIALS", "message": "Email hoặc mật khẩu không chính xác."}),
                )
            else:
                route.fulfill(
                    status=200,
                    content_type="application/json",
                    body=json.dumps({
                        "token": "mock-merchant-jwt",
                        "role": "MERCHANT",
                        "email": "owner@highlands-demo.vn",
                        "name": "Nguyễn Minh Hoàng",
                        "tenantId": "tenant_01HZX9ABCD123456",
                        "tenantName": "Highlands Coffee Demo",
                        "tenantStatus": "APPROVED",
                    }),
                )
            return

        if path == "/api/portal/auth/register" and method == "POST":
            route.fulfill(
                status=201,
                content_type="application/json",
                body=json.dumps({
                    "merchantId": "merch_01JXYZNEW",
                    "tenantId": "tenant_01JXYZNEW_999",
                    "businessName": "Cửa Hàng Cà Phê Demo",
                    "email": "new-merchant@demo.vn",
                    "status": "PENDING",
                }),
            )
            return

        if path == "/api/portal/api-keys" and method == "POST":
            route.fulfill(
                status=201,
                content_type="application/json",
                body=json.dumps({
                    "id": "key_03JXYZ_CREATED",
                    "apiKey": "op_live_pk_newly_created_pos_terminal_001122334455",
                    "apiSecret": "op_live_sec_super_secret_one_time_token_99887766554433221100",
                    "name": "POS Terminal Newly Created",
                    "status": "ACTIVE",
                    "scopes": "ISSUE,REDEEM,READ",
                    "createdAt": "2026-12-09T17:00:00Z",
                    "revokedAt": None,
                }),
            )
            return

        if path.startswith("/api/portal/transactions/") and method == "POST":
            if cfg.tx_mode == "error_500":
                route.fulfill(
                    status=500,
                    content_type="application/json",
                    body=json.dumps({"code": "UPSTREAM_TIMEOUT", "message": "Gateway timeout khi ghi nhận giao dịch"}),
                )
            elif cfg.tx_mode == "held":
                route.fulfill(
                    status=200,
                    content_type="application/json",
                    body=json.dumps({
                        "status": "HELD",
                        "heldTransactionId": "held_01JXYZ_HIGH_AMOUNT_998877",
                        "alertId": "anom_01JXYZOPEN987654321",
                        "customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001",
                        "message": "Giao dịch vượt ngưỡng an toàn 500 điểm/lần và đang được tạm giữ để rà soát.",
                    }),
                )
            else:
                route.fulfill(
                    status=200,
                    content_type="application/json",
                    body=json.dumps({
                        "transactionId": "tx_01JXYZ_SUCCESS_1122334455",
                        "customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001",
                        "orderId": "ORD-2026-9988",
                        "pointsIssued": 250,
                        "balance": 128700,
                        "settlementStatus": "PENDING",
                        "settlementMode": "LIVE_SUI",
                        "status": "RECORDED",
                    }),
                )
            return

        if path.startswith("/api/portal/audit-evidence/") and path.endswith("/download"):
            bundle_id = path.split("/")[-2]
            route.fulfill(
                status=200,
                content_type="application/json",
                body=json.dumps({
                    "id": bundle_id,
                    "manifest": {
                        "bundleId": bundle_id,
                        "tenantId": "tenant_01HZX9ABCD123456",
                        "merkleRootSha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                        "suiTxDigest": "7b9f2c4e8a1d3f5b6c9e0a2d4f6b8c1e3a5d7f9b0c2e4a6d8f1b3c5e7a9d0b2c",
                        "entries": [
                            {"txId": "tx_01JXYZ998877665544332211", "customerId": "CUST-VIP-LONG-IDENTIFIER-2026-0001", "points": 1250, "type": "ISSUE"},
                            {"txId": "tx_01JXYZ887766554433221100", "customerId": "CUST-GOLD-ENTERPRISE-2026-0002", "points": 500, "type": "REDEEM"},
                        ],
                    },
                }),
            )
            return

        if path.startswith("/api/portal/audit-evidence/") and path.endswith("/verify"):
            bundle_id = path.split("/")[-2]
            route.fulfill(
                status=200,
                content_type="application/json",
                body=json.dumps({
                    "bundleId": bundle_id,
                    "verified": True,
                    "hashMatches": True,
                    "anchorRecorded": True,
                    "walrusBlobId": "walrus_blob_8k9m2p4q7r1t5v8x0z3b6n9m2q5w8e1r4t7y0u3i6o9p",
                    "walrusAccessible": True,
                    "encryptionAlgorithm": "AES-256-GCM",
                    "encryptionMode": "SEAL_HYBRID",
                    "suiTxDigest": "7b9f2c4e8a1d3f5b6c9e0a2d4f6b8c1e3a5d7f9b0c2e4a6d8f1b3c5e7a9d0b2c",
                    "checkedAt": "2026-12-09T17:05:00Z",
                }),
            )
            return

        if path == "/api/customer/qr-token" and method == "POST":
            route.fulfill(
                status=200,
                content_type="application/json",
                body=json.dumps({
                    "qrToken": "OPQR1.bW9ja19wYXlsb2Fk.bW9ja19zaWc",
                    "expiresAt": "2027-01-01T00:01:00Z",
                    "ttlSeconds": 60,
                }),
            )
            return

        if path in payloads:
            route.fulfill(
                status=200,
                content_type="application/json",
                body=json.dumps(payloads[path]),
            )
            return

        # Default fallback for any auxiliary POST/PUT/PATCH/GET endpoint
        route.fulfill(status=200, content_type="application/json", body=json.dumps({}))

    context.route("**/api/**", handle_route)


AUDIT_JS = """
(opts) => {
  const skipMainFixedOcclusion = Boolean(opts && opts.skipFixedOcclusion);
  const issues = [];
  const vw = window.innerWidth;
  const vh = window.innerHeight;
  const docEl = document.documentElement;
  const body = document.body;

  // 1. Page-level horizontal overflow
  if (docEl.scrollWidth > docEl.clientWidth) {
    issues.push(`horizontal_overflow_html: scrollWidth=${docEl.scrollWidth} > clientWidth=${docEl.clientWidth}`);
  }
  if (body && body.scrollWidth > docEl.clientWidth) {
    issues.push(`horizontal_overflow_body: body.scrollWidth=${body.scrollWidth} > clientWidth=${docEl.clientWidth}`);
  }

  // Nested <main> check
  const mains = Array.from(document.querySelectorAll('main'));
  if (mains.length > 1) {
    issues.push(`nested_main_elements: found ${mains.length} <main> elements`);
  }

  // scroll-padding-top check (>= 76px)
  const scrollPaddingTop = parseFloat(getComputedStyle(docEl).scrollPaddingTop || '0');
  if (!Number.isFinite(scrollPaddingTop) || scrollPaddingTop < 76) {
    issues.push(`scroll_padding_top_too_small: ${getComputedStyle(docEl).scrollPaddingTop} (< 76px)`);
  }

  const isVisible = (el) => {
    const style = getComputedStyle(el);
    if (style.display === 'none' || style.visibility === 'hidden') return false;
    const rect = el.getBoundingClientRect();
    if (rect.width <= 0.5 || rect.height <= 0.5) return false;
    return true;
  };

  const isInsideBoundedScrollRegion = (el) => {
    let cur = el.parentElement;
    while (cur && cur !== document.body && cur !== docEl) {
      const style = getComputedStyle(cur);
      const isScrollCls = cur.matches('[data-scroll-region], .overflow-x-auto, .portal-table-scroll, .admin-tenant-table-scroll, .admin-settlement-table-scroll, .admin-audit-table-scroll');
      const hasOverflowX = style.overflowX === 'auto' || style.overflowX === 'scroll';
      if (isScrollCls || hasOverflowX) {
        const r = cur.getBoundingClientRect();
        if (r.left >= -1 && r.right <= vw + 1) {
          return true;
        }
        return false;
      }
      cur = cur.parentElement;
    }
    return false;
  };

  const describeEl = (el) => {
    const tag = el.tagName.toLowerCase();
    const id = el.id ? `#${el.id}` : '';
    const cls = typeof el.className === 'string' && el.className.trim()
      ? '.' + el.className.trim().split(/\\s+/).slice(0, 3).join('.')
      : '';
    const txt = (el.innerText || el.getAttribute('aria-label') || el.getAttribute('placeholder') || '').trim().replace(/\\s+/g, ' ').slice(0, 36);
    return `${tag}${id}${cls}${txt ? `("${txt}")` : ''}`;
  };

  const controlSelector = 'a, button, input, select, textarea, [role="tab"], [role="menuitem"]';
  const allControls = Array.from(document.querySelectorAll(controlSelector)).filter(isVisible);

  // 2. Interactive / nav clipping outside viewport + oversized checkboxes
  for (const el of allControls) {
    const r = el.getBoundingClientRect();
    if ((r.left < -1 || r.right > vw + 1) && !isInsideBoundedScrollRegion(el)) {
      issues.push(`control_clipped_x: ${describeEl(el)} rect=[${r.left.toFixed(1)}, ${r.right.toFixed(1)}] vw=${vw}`);
    }
    if (el.tagName === 'INPUT' && el.getAttribute('type') === 'checkbox') {
      if (r.height > 28 || r.width > 28) {
        issues.push(`oversized_checkbox: ${describeEl(el)} size=${r.width.toFixed(1)}x${r.height.toFixed(1)}`);
      }
    }
  }

  // Closed #portal-nav-menu and #admin-nav-drawer (< 1024px) must be hidden/unmounted
  const navMenu = document.getElementById('portal-nav-menu');
  if (navMenu && !navMenu.classList.contains('open')) {
    const s = getComputedStyle(navMenu);
    const r = navMenu.getBoundingClientRect();
    if (s.display !== 'none' && s.visibility !== 'hidden' && r.width > 0 && r.height > 0) {
      issues.push(`closed_portal_nav_menu_visible: width=${r.width} height=${r.height} visibility=${s.visibility}`);
    }
  }
  const adminDrawer = document.getElementById('admin-nav-drawer');
  const adminDrawerPanel = adminDrawer ? adminDrawer.querySelector('.admin-drawer-panel') : null;
  if (adminDrawer && vw < 1024 && !adminDrawer.classList.contains('open')) {
    const s = getComputedStyle(adminDrawer);
    const r = adminDrawer.getBoundingClientRect();
    const ps = adminDrawerPanel ? getComputedStyle(adminDrawerPanel) : null;
    const pr = adminDrawerPanel ? adminDrawerPanel.getBoundingClientRect() : null;
    if (s.display !== 'none' && s.visibility !== 'hidden' && r.width > 0 && r.height > 0) {
      issues.push(`closed_admin_drawer_visible: width=${r.width} height=${r.height} visibility=${s.visibility}`);
    }
    if (adminDrawerPanel && ps && pr && s.display !== 'none' && ps.display !== 'none' && ps.visibility !== 'hidden' && pr.width > 0 && pr.height > 0) {
      issues.push(`closed_admin_drawer_panel_visible: width=${pr.width} height=${pr.height}`);
    }
  }

  const checkPairwiseOverlap = (elements, scopeName) => {
    const rects = elements.map((el) => ({ el, r: el.getBoundingClientRect() }));
    for (let i = 0; i < rects.length; i++) {
      for (let j = i + 1; j < rects.length; j++) {
        const a = rects[i];
        const b = rects[j];
        if (a.el.contains(b.el) || b.el.contains(a.el)) continue;
        const ox = Math.min(a.r.right, b.r.right) - Math.max(a.r.left, b.r.left);
        const oy = Math.min(a.r.bottom, b.r.bottom) - Math.max(a.r.top, b.r.top);
        if (ox > 1.5 && oy > 1.5) {
          issues.push(`overlap_${scopeName}: ${describeEl(a.el)} overlaps ${describeEl(b.el)} by ${ox.toFixed(1)}x${oy.toFixed(1)}`);
        }
      }
    }
  };

  // 3a. Controls within <main>
  const mainEl = document.querySelector('main');
  if (mainEl) {
    const mainControls = Array.from(mainEl.querySelectorAll(controlSelector)).filter((el) => {
      if (!isVisible(el)) return false;
      if (el.closest('header.public-header')) return false;
      return true;
    });
    checkPairwiseOverlap(mainControls, 'main');
  }

  // 3b. Controls within .portal-topbar (excluding #portal-nav-menu descendants) + .public-header + open menus/drawers
  const topbar = document.querySelector('.portal-topbar');
  if (topbar) {
    const topbarControls = Array.from(topbar.querySelectorAll(controlSelector)).filter(
      (el) => isVisible(el) && !el.closest('#portal-nav-menu')
    );
    checkPairwiseOverlap(topbarControls, 'topbar');

    // Regression: Topbar BrandMark icon must remain visible (non-zero >= 24x24) on Merchant (all widths) & Admin (< 1024px)
    const isAdminPortal = Boolean(document.querySelector('.admin-portal'));
    if (!isAdminPortal || vw < 1024) {
      const brandMark = topbar.querySelector('.topbar-left .brand .brand-mark');
      if (!brandMark) {
        issues.push('topbar_brand_mark_missing');
      } else {
        const bms = getComputedStyle(brandMark);
        const bmr = brandMark.getBoundingClientRect();
        const svg = brandMark.querySelector('svg');
        const svgr = svg ? svg.getBoundingClientRect() : null;
        if (bms.display === 'none' || bms.visibility === 'hidden' || bmr.width < 24 || bmr.height < 24) {
          issues.push(`topbar_brand_mark_hidden_or_squashed: display=${bms.display} visibility=${bms.visibility} size=${bmr.width.toFixed(1)}x${bmr.height.toFixed(1)}`);
        } else if (svgr && (svgr.width < 20 || svgr.height < 20)) {
          issues.push(`topbar_brand_mark_svg_squashed: size=${svgr.width.toFixed(1)}x${svgr.height.toFixed(1)}`);
        }
      }
    }
  }
  const publicHeader = document.querySelector('header.public-header');
  if (publicHeader) {
    const pubControls = Array.from(publicHeader.querySelectorAll(controlSelector)).filter(isVisible);
    checkPairwiseOverlap(pubControls, 'public_header');
  }
  if (navMenu && isVisible(navMenu)) {
    const menuControls = Array.from(navMenu.querySelectorAll(controlSelector)).filter(isVisible);
    checkPairwiseOverlap(menuControls, 'portal_nav_menu');
    const mr = navMenu.getBoundingClientRect();
    if (mr.left < -1 || mr.right > vw + 1) {
      issues.push(`open_portal_nav_menu_clipped_x: [${mr.left.toFixed(1)}, ${mr.right.toFixed(1)}] vw=${vw}`);
    }
    if (mr.bottom > vh + 1) {
      issues.push(`open_portal_nav_menu_clipped_y: bottom=${mr.bottom.toFixed(1)} vh=${vh}`);
    }
  }
  const drawerTarget = adminDrawerPanel || adminDrawer;
  if (adminDrawer && adminDrawer.classList.contains('open') && drawerTarget && isVisible(drawerTarget)) {
    const drawerControls = Array.from(drawerTarget.querySelectorAll(controlSelector)).filter(isVisible);
    checkPairwiseOverlap(drawerControls, 'admin_nav_drawer');
    const dr = drawerTarget.getBoundingClientRect();
    if (dr.left < -1 || dr.right > vw + 1) {
      issues.push(`open_admin_drawer_clipped_x: [${dr.left.toFixed(1)}, ${dr.right.toFixed(1)}] vw=${vw}`);
    }
  }

  // 3c. Fixed elements occluding <main> / <footer> interactive controls
  if (!skipMainFixedOcclusion) {
    const fixedEls = Array.from(document.querySelectorAll('*')).filter((el) => {
      const s = getComputedStyle(el);
      if (s.position !== 'fixed') return false;
      if (s.display === 'none' || s.visibility === 'hidden' || s.pointerEvents === 'none') return false;
      const r = el.getBoundingClientRect();
      if (r.width <= 0.5 || r.height <= 0.5) return false;
      // Exclude desktop admin sidebar (which sits in its own 240px/258px rail outside .portal-workspace)
      if (el.classList.contains('portal-sidebar') && vw >= 1024) return false;
      // Exclude transient dismissible toast overlay
      if (el.closest('[data-toast-viewport="true"]')) return false;
      return true;
    });

    const targetControls = Array.from(
      document.querySelectorAll('main a, main button, main input, main select, main textarea, main [role="tab"], footer a, footer button')
    ).filter((el) => isVisible(el) && !el.closest('header.public-header'));

    for (const fixedEl of fixedEls) {
      const fr = fixedEl.getBoundingClientRect();
      for (const ctrl of targetControls) {
        if (fixedEl.contains(ctrl) || ctrl.contains(fixedEl)) continue;
        const cr = ctrl.getBoundingClientRect();
        // Only test controls currently within viewport vertically
        if (cr.bottom <= 0 || cr.top >= vh) continue;
        const ox = Math.min(fr.right, cr.right) - Math.max(fr.left, cr.left);
        const oy = Math.min(fr.bottom, cr.bottom) - Math.max(fr.top, cr.top);
        if (ox > 1.5 && oy > 1.5) {
          issues.push(`fixed_occlusion: ${describeEl(fixedEl)} overlaps ${describeEl(ctrl)} by ${ox.toFixed(1)}x${oy.toFixed(1)}`);
        }
      }
    }
  }

  // 3d. Intra-table hit-test non-occlusion (catches sticky column overlapping buttons/status badges)
  const tables = Array.from(document.querySelectorAll('.portal-main table')).filter(isVisible);
  for (const tbl of tables) {
    const scrollContainer = tbl.closest('[data-scroll-region], .overflow-x-auto, .portal-table-scroll, .admin-tenant-table-scroll, .admin-settlement-table-scroll, .admin-audit-table-scroll') || tbl;
    const scRect = scrollContainer.getBoundingClientRect();
    const minX = Math.max(0, scRect.left) + 2;
    const maxX = Math.min(vw, scRect.right) - 2;
    const minY = Math.max(76, scRect.top) + 2;
    const maxY = Math.min(vh, scRect.bottom) - 2;
    if (maxX <= minX || maxY <= minY) continue;

    const tableTargets = Array.from(
      tbl.querySelectorAll('tbody button, tbody a, tbody input, tbody select, tbody .status-badge, tbody .admin-tenant-status, tbody .admin-audit-result')
    ).filter(isVisible);

    for (const target of tableTargets) {
      const tr = target.getBoundingClientRect();
      // Only hit-test targets fully inside the visible scroll viewport
      if (tr.left < minX || tr.right > maxX || tr.top < minY || tr.bottom > maxY) continue;
      const cy = (tr.top + tr.bottom) / 2;
      const points = [
        [(tr.left + tr.right) / 2, cy, 'center'],
      ];
      if (tr.width >= 10) {
        points.push([tr.right - 3, cy, 'right_edge']);
      }
      for (const [px, py, label] of points) {
        const hit = document.elementFromPoint(px, py);
        if (!hit) continue;
        if (target === hit || target.contains(hit) || hit.contains(target)) continue;
        const targetTd = target.closest('td, th');
        const hitTd = hit.closest('td, th');
        if (hitTd && targetTd && hitTd !== targetTd) {
          issues.push(`table_cell_occlusion(${label}): ${describeEl(target)} occluded by ${describeEl(hit)} inside ${describeEl(hitTd)}`);
        } else if (target.matches('button, a, input, select')) {
          issues.push(`table_control_occlusion(${label}): ${describeEl(target)} occluded by ${describeEl(hit)}`);
        }
      }
    }
  }

  return {
    issues,
    metrics: {
      vw,
      vh,
      scrollWidth: docEl.scrollWidth,
      clientWidth: docEl.clientWidth,
      scrollHeight: docEl.scrollHeight,
      scrollPaddingTop,
      controlsChecked: allControls.length,
    },
  };
}
"""


def wait_for_page_ready(page: Page) -> None:
    page.wait_for_load_state("load")
    deadline = time.monotonic() + 10.0
    while time.monotonic() < deadline:
        busy = page.evaluate(
            """() => {
              if (document.querySelector('.portal-loading')) return true;
              const txt = (document.body?.innerText || '').trim();
              if (!txt) return true;
              if (txt.includes('Đang kiểm tra phiên đăng nhập') || txt.includes('Đang kiểm tra thông tin Google OIDC')) return true;
              if (/Đang tải(\\s|\\.\\.\\.|…|$)/m.test(txt)) return true;
              return false;
            }"""
        )
        if not busy:
            break
        page.wait_for_timeout(60)
    page.wait_for_timeout(60)


def slugify(name: str) -> str:
    clean = name.strip("/").replace("/", "_") or "home"
    return "".join(c if c.isalnum() or c in ("-", "_") else "_" for c in clean)


def run_dom_audit(page: Page, skip_fixed_occlusion: bool = False) -> tuple[list[str], dict[str, Any]]:
    page.evaluate("window.scrollTo(0, 0)")
    page.wait_for_timeout(40)
    top_res = page.evaluate(AUDIT_JS, {"skipFixedOcclusion": skip_fixed_occlusion})

    max_y = page.evaluate("Math.max(0, document.documentElement.scrollHeight - window.innerHeight)")
    bottom_issues: list[str] = []
    if max_y > 10:
        page.evaluate(f"window.scrollTo(0, {int(max_y)})")
        page.wait_for_timeout(50)
        bot_res = page.evaluate(AUDIT_JS, {"skipFixedOcclusion": skip_fixed_occlusion})
        bottom_issues = [f"[scrolled_bottom] {item}" for item in bot_res["issues"]]
        page.evaluate("window.scrollTo(0, 0)")
        page.wait_for_timeout(30)

    # Deduplicate while preserving order
    combined = list(dict.fromkeys([*top_res["issues"], *bottom_issues]))
    return combined, top_res["metrics"]


def save_screenshot(page: Page, screenshots_dir: Path | None, label: str, vw: int, vh: int, full_page: bool = False) -> None:
    if screenshots_dir is None:
        return
    screenshots_dir.mkdir(parents=True, exist_ok=True)
    suffix = "_full" if full_page else ""
    out = screenshots_dir / f"{slugify(label)}_{vw}x{vh}{suffix}.png"
    page.screenshot(path=str(out), full_page=full_page)


@dataclass
class CheckResult:
    name: str
    viewport: str
    passed: bool
    issues: list[str] = field(default_factory=list)
    metrics: dict[str, Any] = field(default_factory=dict)


def create_context(
    browser: Browser,
    vw: int,
    vh: int,
    cfg: MockConfig,
    auth_state: dict[str, Any] | None = None,
    onboarding_state: dict[str, Any] | None = None,
) -> tuple[BrowserContext, Page, list[str]]:
    context = browser.new_context(viewport={"width": vw, "height": vh})
    install_api_routes(context, cfg)

    init_parts: list[str] = []
    if auth_state is not None:
        init_parts.append(f"window.localStorage.setItem('octapoint-auth', {json.dumps(json.dumps(auth_state))});")
    else:
        init_parts.append("window.localStorage.removeItem('octapoint-auth');")

    if onboarding_state is not None:
        init_parts.append(
            f"window.sessionStorage.setItem('octapoint_google_onboarding', {json.dumps(json.dumps(onboarding_state))});"
        )
    else:
        init_parts.append("window.sessionStorage.removeItem('octapoint_google_onboarding');")

    context.add_init_script("\n".join(init_parts))
    page = context.new_page()
    page_errors: list[str] = []
    page.on("pageerror", lambda exc: page_errors.append(str(exc)))
    return context, page, page_errors


def verify_viewport_routes(
    browser: Browser,
    vw: int,
    vh: int,
    base_url: str,
    screenshots_dir: Path | None,
    capture_all: bool,
) -> list[CheckResult]:
    results: list[CheckResult] = []
    cfg = MockConfig()
    groups: list[tuple[str, list[str], dict[str, Any] | None]] = [
        ("public_auth", PUBLIC_AUTH_ROUTES, None),
        ("merchant", MERCHANT_ROUTES, MERCHANT_AUTH_STATE),
        ("admin", ADMIN_ROUTES, ADMIN_AUTH_STATE),
    ]

    for _, routes, auth_state in groups:
        shared_ctx: BrowserContext | None = None
        shared_page: Page | None = None
        shared_errors: list[str] = []
        try:
            for route in routes:
                if route == "/onboarding/google":
                    ctx, page, page_errors = create_context(
                        browser, vw, vh, cfg, auth_state=auth_state, onboarding_state=GOOGLE_ONBOARDING_STATE
                    )
                    try:
                        page.goto(f"{base_url}{route}", wait_until="domcontentloaded", timeout=20_000)
                        wait_for_page_ready(page)
                        issues, metrics = run_dom_audit(page)
                        if page_errors:
                            issues.extend([f"pageerror: {e}" for e in page_errors])
                        passed = len(issues) == 0
                        results.append(CheckResult(name=f"route:{route}", viewport=f"{vw}x{vh}", passed=passed, issues=issues, metrics=metrics))
                        if screenshots_dir is not None:
                            if capture_all or route in REPRESENTATIVE_SCREENSHOT_ROUTES:
                                save_screenshot(page, screenshots_dir, route, vw, vh, full_page=False)
                                save_screenshot(page, screenshots_dir, route, vw, vh, full_page=True)
                            if not passed:
                                save_screenshot(page, screenshots_dir / "failures", route, vw, vh, full_page=True)
                    except Exception as exc:
                        results.append(CheckResult(name=f"route:{route}", viewport=f"{vw}x{vh}", passed=False, issues=[f"exception: {exc}"]))
                    finally:
                        ctx.close()
                    continue

                if shared_ctx is None or shared_page is None:
                    shared_ctx, shared_page, shared_errors = create_context(browser, vw, vh, cfg, auth_state=auth_state)
                shared_errors.clear()
                try:
                    shared_page.goto(f"{base_url}{route}", wait_until="domcontentloaded", timeout=20_000)
                    wait_for_page_ready(shared_page)
                    issues, metrics = run_dom_audit(shared_page)
                    if shared_errors:
                        issues.extend([f"pageerror: {e}" for e in shared_errors])

                    passed = len(issues) == 0
                    results.append(CheckResult(name=f"route:{route}", viewport=f"{vw}x{vh}", passed=passed, issues=issues, metrics=metrics))

                    if screenshots_dir is not None:
                        if capture_all or route in REPRESENTATIVE_SCREENSHOT_ROUTES:
                            save_screenshot(shared_page, screenshots_dir, route, vw, vh, full_page=False)
                            save_screenshot(shared_page, screenshots_dir, route, vw, vh, full_page=True)
                        if not passed:
                            save_screenshot(shared_page, screenshots_dir / "failures", route, vw, vh, full_page=True)
                except Exception as exc:
                    results.append(CheckResult(name=f"route:{route}", viewport=f"{vw}x{vh}", passed=False, issues=[f"exception: {exc}"]))
                    shared_ctx.close()
                    shared_ctx = None
                    shared_page = None
        finally:
            if shared_ctx is not None:
                shared_ctx.close()

    return results


def verify_all_routes(
    browser: Browser,
    base_url: str,
    screenshots_dir: Path | None,
    capture_all: bool,
) -> list[CheckResult]:
    results: list[CheckResult] = []
    for vw, vh in VIEWPORTS:
        results.extend(verify_viewport_routes(browser, vw, vh, base_url, screenshots_dir, capture_all))
    return results


def verify_interactive_and_conditional_states(
    browser: Browser,
    base_url: str,
    screenshots_dir: Path | None,
) -> list[CheckResult]:
    results: list[CheckResult] = []

    # 1. Merchant hamburger menu open/close (top & scrolled at 400px) across viewports
    for vw, vh in VIEWPORTS:
        cfg = MockConfig()
        ctx, page, page_errors = create_context(browser, vw, vh, cfg, auth_state=MERCHANT_AUTH_STATE)
        issues: list[str] = []
        try:
            page.goto(f"{base_url}/merchant/history", wait_until="domcontentloaded", timeout=20_000)
            wait_for_page_ready(page)

            if vw >= 1024:
                sidebar = page.locator(".merchant-portal .portal-sidebar")
                menu_btn = page.locator(".merchant-portal button.topbar-menu-btn")
                if not sidebar.is_visible():
                    issues.append("merchant_sidebar_not_visible_on_desktop")
                if menu_btn.is_visible():
                    issues.append("merchant_menu_button_visible_on_desktop")
                results.append(CheckResult(name="interactive:merchant_desktop_sidebar", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
                continue

            menu_btn = page.locator("button.topbar-menu-btn")
            menu = page.locator("#portal-nav-menu")

            # Closed initially
            if menu.count() > 0:
                closed_ok = page.evaluate(
                    """() => {
                      const m = document.getElementById('portal-nav-menu');
                      if (!m) return true;
                      const s = getComputedStyle(m);
                      const r = m.getBoundingClientRect();
                      return s.display === 'none' || s.visibility === 'hidden' || r.width === 0 || r.height === 0;
                    }"""
                )
                if not closed_ok:
                    issues.append("merchant_menu_not_hidden_when_closed")

            # Open at top
            menu_btn.click()
            page.wait_for_timeout(150)
            open_check = page.evaluate(
                """() => {
                  const btn = document.querySelector('button.topbar-menu-btn');
                  const m = document.getElementById('portal-nav-menu');
                  if (!btn || !m) return { ok: false, reason: 'missing_btn_or_menu' };
                  const s = getComputedStyle(m);
                  const br = btn.getBoundingClientRect();
                  const mr = m.getBoundingClientRect();
                  if (s.display === 'none' || s.visibility === 'hidden' || mr.width === 0 || mr.height === 0) {
                    return { ok: false, reason: 'menu_not_visible_when_open' };
                  }
                  if (mr.top < br.bottom - 4 || mr.top > window.innerHeight - 40) {
                    return { ok: false, reason: `menu_misaligned_top=${mr.top}_btnBottom=${br.bottom}` };
                  }
                  if (mr.bottom > window.innerHeight + 1 || mr.right > window.innerWidth + 1 || mr.left < -1) {
                    return { ok: false, reason: `menu_clipped_viewport=[${mr.left},${mr.top},${mr.right},${mr.bottom}]` };
                  }
                  return { ok: true };
                }"""
            )
            if not open_check.get("ok"):
                issues.append(f"merchant_menu_top: {open_check.get('reason')}")
            else:
                audit_issues, _ = run_dom_audit(page, skip_fixed_occlusion=True)
                issues.extend(audit_issues)

            if screenshots_dir is not None:
                save_screenshot(page, screenshots_dir, "interactive_merchant_menu_open_top", vw, vh, full_page=False)

            # Escape closes
            page.keyboard.press("Escape")
            page.wait_for_timeout(150)
            if menu.count() > 0 and menu.is_visible():
                issues.append("merchant_menu_did_not_close_on_escape")

            # Scroll to 400px and re-open
            page.evaluate("window.scrollTo(0, 400)")
            page.wait_for_timeout(150)
            menu_btn.click()
            page.wait_for_timeout(150)
            scrolled_check = page.evaluate(
                """() => {
                  const btn = document.querySelector('button.topbar-menu-btn');
                  const m = document.getElementById('portal-nav-menu');
                  if (!btn || !m) return { ok: false, reason: 'missing_btn_or_menu_scrolled' };
                  const br = btn.getBoundingClientRect();
                  const mr = m.getBoundingClientRect();
                  if (mr.width === 0 || mr.height === 0) return { ok: false, reason: 'menu_not_visible_scrolled' };
                  if (mr.top < br.bottom - 4 || mr.top > br.bottom + 24) {
                    return { ok: false, reason: `menu_detached_on_scroll: menuTop=${mr.top} btnBottom=${br.bottom}` };
                  }
                  if (mr.bottom > window.innerHeight + 1) {
                    return { ok: false, reason: `menu_overflow_bottom_scrolled=${mr.bottom} vh=${window.innerHeight}` };
                  }
                  return { ok: true };
                }"""
            )
            if not scrolled_check.get("ok"):
                issues.append(f"merchant_menu_scrolled: {scrolled_check.get('reason')}")
            if screenshots_dir is not None and vw == 375:
                save_screenshot(page, screenshots_dir, "interactive_merchant_menu_open_scrolled", vw, vh, full_page=False)

            # Link click closes menu & navigates
            page.locator('#portal-nav-menu a[href="/merchant/analytics"]').click()
            page.wait_for_url("**/merchant/analytics", timeout=10_000)
            wait_for_page_ready(page)
            if menu.count() > 0 and menu.is_visible():
                issues.append("merchant_menu_still_open_after_link_click")

            if page_errors:
                issues.extend([f"pageerror: {e}" for e in page_errors])

            results.append(CheckResult(name="interactive:merchant_hamburger_menu", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
        except Exception as exc:
            snippet = ""
            try:
                snippet = page.evaluate("() => (document.body?.innerText || '').slice(0, 120)")
            except Exception:
                pass
            issues.append(f"exception: {exc} (body={snippet!r})")
            results.append(CheckResult(name="interactive:merchant_hamburger_menu", viewport=f"{vw}x{vh}", passed=False, issues=issues))
        finally:
            ctx.close()

    # 2. Admin drawer open/close at 375x812 & 768x1024 + resize reset across 1024px
    for vw, vh in [(375, 812), (768, 1024)]:
        cfg = MockConfig()
        ctx, page, page_errors = create_context(browser, vw, vh, cfg, auth_state=ADMIN_AUTH_STATE)
        issues = []
        try:
            page.goto(f"{base_url}/admin", wait_until="domcontentloaded", timeout=20_000)
            wait_for_page_ready(page)

            toggle_btn = page.locator('button[aria-controls="admin-nav-drawer"]')
            drawer = page.locator("#admin-nav-drawer")
            drawer_panel = page.locator("#admin-nav-drawer .admin-drawer-panel")

            if toggle_btn.count() == 0:
                issues.append("missing_admin_drawer_toggle_button")
            else:
                # Verify closed initially
                if drawer.count() > 0 and (drawer.is_visible() or (drawer_panel.count() > 0 and drawer_panel.is_visible())):
                    issues.append("admin_drawer_visible_when_closed")

                toggle_btn.click()
                page.wait_for_timeout(180)
                if drawer.count() == 0 or drawer_panel.count() == 0 or not drawer_panel.is_visible():
                    issues.append("admin_drawer_did_not_open")
                else:
                    audit_issues, _ = run_dom_audit(page, skip_fixed_occlusion=True)
                    issues.extend(audit_issues)
                    if screenshots_dir is not None:
                        save_screenshot(page, screenshots_dir, "interactive_admin_drawer_open", vw, vh, full_page=False)

                    # Escape closes
                    page.keyboard.press("Escape")
                    page.wait_for_timeout(150)
                    if drawer_panel.count() > 0 and drawer_panel.is_visible():
                        issues.append("admin_drawer_did_not_close_on_escape")

                    # Reopen & click link closes
                    toggle_btn.click()
                    page.wait_for_timeout(150)
                    page.locator('#admin-nav-drawer a[href="/admin/tenants"]').click()
                    page.wait_for_url("**/admin/tenants", timeout=10_000)
                    wait_for_page_ready(page)
                    if drawer_panel.count() > 0 and drawer_panel.is_visible():
                        issues.append("admin_drawer_still_open_after_link_click")

                    # Reopen and resize across 1024px -> drawer must reset/close
                    toggle_btn.click()
                    page.wait_for_timeout(150)
                    page.set_viewport_size({"width": 1024, "height": 768})
                    page.wait_for_timeout(200)
                    if drawer_panel.count() > 0 and drawer_panel.is_visible():
                        issues.append("admin_drawer_remained_open_above_1024px")
                    page.set_viewport_size({"width": vw, "height": vh})
                    page.wait_for_timeout(150)
                    if drawer_panel.count() > 0 and drawer_panel.is_visible():
                        issues.append("admin_drawer_did_not_reset_after_crossing_1024px")

            if page_errors:
                issues.extend([f"pageerror: {e}" for e in page_errors])
            results.append(CheckResult(name="interactive:admin_drawer", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
        except Exception as exc:
            issues.append(f"exception: {exc}")
            results.append(CheckResult(name="interactive:admin_drawer", viewport=f"{vw}x{vh}", passed=False, issues=issues))
        finally:
            ctx.close()

    # 3. Merchant API Keys "Secret Created" banner at 375x812
    cfg = MockConfig()
    ctx, page, page_errors = create_context(browser, 375, 812, cfg, auth_state=MERCHANT_AUTH_STATE)
    issues = []
    try:
        page.goto(f"{base_url}/merchant/api-keys", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        page.fill('input[placeholder*="Tên API Key"]', "POS Mobile Terminal 09")
        page.click('button[type="submit"]')
        page.wait_for_selector("text=Hãy sao chép Secret Key ngay bây giờ", timeout=5_000)
        audit_issues, _ = run_dom_audit(page)
        issues.extend(audit_issues)
        if page_errors:
            issues.extend([f"pageerror: {e}" for e in page_errors])
        if screenshots_dir is not None:
            save_screenshot(page, screenshots_dir, "interactive_api_keys_secret_created", 375, 812, full_page=True)
        results.append(CheckResult(name="interactive:api_keys_secret_banner", viewport="375x812", passed=len(issues) == 0, issues=issues))
    except Exception as exc:
        issues.append(f"exception: {exc}")
        results.append(CheckResult(name="interactive:api_keys_secret_banner", viewport="375x812", passed=False, issues=issues))
    finally:
        ctx.close()

    # 4. tenantStatus: "PENDING" merchant shell at 375x812
    cfg = MockConfig(tenant_status="PENDING")
    ctx, page, page_errors = create_context(browser, 375, 812, cfg, auth_state=MERCHANT_PENDING_AUTH_STATE)
    issues = []
    try:
        page.goto(f"{base_url}/merchant", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        notice_ok = page.evaluate(
            """() => {
              const notice = document.querySelector('.portal-notice');
              if (!notice) return { ok: false, reason: 'missing_portal_notice' };
              const r = notice.getBoundingClientRect();
              if (r.left < 10 || r.right > window.innerWidth - 10) {
                return { ok: false, reason: `portal_notice_flush_to_edge: left=${r.left} right=${r.right} vw=${window.innerWidth}` };
              }
              return { ok: true };
            }"""
        )
        if not notice_ok.get("ok"):
            issues.append(str(notice_ok.get("reason")))
        audit_issues, _ = run_dom_audit(page)
        issues.extend(audit_issues)
        if page_errors:
            issues.extend([f"pageerror: {e}" for e in page_errors])
        if screenshots_dir is not None:
            save_screenshot(page, screenshots_dir, "interactive_merchant_pending_notice", 375, 812, full_page=True)
        results.append(CheckResult(name="conditional:merchant_pending_status", viewport="375x812", passed=len(issues) == 0, issues=issues))
    except Exception as exc:
        issues.append(f"exception: {exc}")
        results.append(CheckResult(name="conditional:merchant_pending_status", viewport="375x812", passed=False, issues=issues))
    finally:
        ctx.close()

    # 5. role: "STAFF" merchant portal (filtered nav + read-only banners)
    cfg = MockConfig()
    ctx, page, page_errors = create_context(browser, 375, 812, cfg, auth_state=STAFF_AUTH_STATE)
    issues = []
    try:
        page.goto(f"{base_url}/merchant", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        page.locator("button.topbar-menu-btn").click()
        page.wait_for_timeout(120)
        owner_links = page.evaluate(
            """() => {
              const forbidden = ['/merchant/transactions', '/merchant/api-keys', '/merchant/rule-config', '/merchant/campaigns', '/merchant/billing', '/merchant/settings'];
              return forbidden.filter((href) => document.querySelector(`#portal-nav-menu a[href="${href}"]`) !== null);
            }"""
        )
        if owner_links:
            issues.append(f"staff_menu_exposed_owner_links: {owner_links}")
        page.keyboard.press("Escape")

        for staff_route in ["/merchant/transactions", "/merchant/api-keys", "/merchant/rule-config", "/merchant/campaigns"]:
            page.goto(f"{base_url}{staff_route}", wait_until="domcontentloaded", timeout=20_000)
            wait_for_page_ready(page)
            if staff_route in ("/merchant/transactions", "/merchant/api-keys"):
                has_staff_notice = page.evaluate("() => (document.body.innerText || '').includes('STAFF') || (document.body.innerText || '').includes('Staff')")
                if not has_staff_notice:
                    issues.append(f"staff_readonly_banner_missing_on_{staff_route}")
            else:
                readonly_ok = page.evaluate(
                    """() => {
                      const submits = Array.from(document.querySelectorAll('main button[type="submit"]'));
                      return submits.every((b) => b.disabled);
                    }"""
                )
                if not readonly_ok:
                    issues.append(f"staff_submit_not_readonly_on_{staff_route}")
            audit_issues, _ = run_dom_audit(page)
            issues.extend([f"{staff_route}: {x}" for x in audit_issues])

        if page_errors:
            issues.extend([f"pageerror: {e}" for e in page_errors])
        results.append(CheckResult(name="conditional:staff_role_portal", viewport="375x812", passed=len(issues) == 0, issues=issues))
    except Exception as exc:
        issues.append(f"exception: {exc}")
        results.append(CheckResult(name="conditional:staff_role_portal", viewport="375x812", passed=False, issues=issues))
    finally:
        ctx.close()

    # 6. /merchant/transactions HELD result card + pending idempotency banner
    for vw, vh in [(375, 812), (1024, 768)]:
        cfg = MockConfig(tx_mode="held")
        ctx, page, page_errors = create_context(browser, vw, vh, cfg, auth_state=MERCHANT_AUTH_STATE)
        issues = []
        try:
            page.goto(f"{base_url}/merchant/transactions", wait_until="domcontentloaded", timeout=20_000)
            wait_for_page_ready(page)
            page.fill('input[placeholder="VD: 0901234567 hoặc CUST-001"]', "CUST-VIP-LONG-IDENTIFIER-2026-0001")
            page.fill('#tx-order-id', "ORD-HELD-2026-888")
            page.fill('input[type="number"]', "9000000")
            page.click('button[type="submit"]:has-text("Cấp điểm")')
            page.wait_for_selector("text=HELD", timeout=5_000)
            audit_issues, _ = run_dom_audit(page)
            issues.extend(audit_issues)
            if screenshots_dir is not None and vw == 375:
                save_screenshot(page, screenshots_dir, "interactive_transactions_held", vw, vh, full_page=True)

            # Now test pending idempotency banner via 500 error
            cfg.tx_mode = "error_500"
            page.fill('input[placeholder="VD: 0901234567 hoặc CUST-001"]', "CUST-VIP-LONG-IDENTIFIER-2026-0001")
            page.fill('#tx-order-id', "ORD-PENDING-2026-999")
            page.fill('input[type="number"]', "150000")
            page.click('button[type="submit"]:has-text("Cấp điểm")')
            page.wait_for_selector("text=Yêu cầu trước chưa xác nhận được kết quả", timeout=5_000)
            audit_issues2, _ = run_dom_audit(page)
            issues.extend(audit_issues2)
            if page_errors:
                issues.extend([f"pageerror: {e}" for e in page_errors])
            results.append(CheckResult(name="interactive:transactions_held_and_pending", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
        except Exception as exc:
            issues.append(f"exception: {exc}")
            results.append(CheckResult(name="interactive:transactions_held_and_pending", viewport=f"{vw}x{vh}", passed=False, issues=issues))
        finally:
            ctx.close()

    # 7. /merchant/audit decoded manifest <pre> panel open at 375x812 and 1024x768
    for vw, vh in [(375, 812), (1024, 768)]:
        cfg = MockConfig()
        ctx, page, page_errors = create_context(browser, vw, vh, cfg, auth_state=MERCHANT_AUTH_STATE)
        issues = []
        try:
            page.goto(f"{base_url}/merchant/audit", wait_until="domcontentloaded", timeout=20_000)
            wait_for_page_ready(page)
            # Click first visible "Giải mã JSON" button (works on mobile card or desktop table)
            btn = page.locator('button:has-text("Giải mã JSON"):visible').first
            btn.click()
            page.wait_for_selector("text=Nội dung Manifest đã giải mã", timeout=5_000)
            audit_issues, _ = run_dom_audit(page)
            issues.extend(audit_issues)
            if screenshots_dir is not None:
                save_screenshot(page, screenshots_dir, "interactive_audit_manifest", vw, vh, full_page=True)
            if page_errors:
                issues.extend([f"pageerror: {e}" for e in page_errors])
            results.append(CheckResult(name="interactive:audit_decoded_manifest", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
        except Exception as exc:
            issues.append(f"exception: {exc}")
            results.append(CheckResult(name="interactive:audit_decoded_manifest", viewport=f"{vw}x{vh}", passed=False, issues=issues))
        finally:
            ctx.close()

    # 8. Auth fallbacks: /login error alert + OIDC unconfigured, /register created, /onboarding/google missing session
    cfg = MockConfig(oidc_configured=False, login_fail=True)
    ctx, page, page_errors = create_context(browser, 375, 812, cfg, auth_state=None, onboarding_state=None)
    issues = []
    try:
        # /login error + OIDC unconfigured
        page.goto(f"{base_url}/login", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        page.wait_for_selector("text=APP_OIDC_GOOGLE_CLIENT_ID", timeout=5_000)
        page.fill('input[type="email"]', "wrong@demo.vn")
        page.fill('input[type="password"]', "wrongpass")
        page.click('button[type="submit"]')
        page.wait_for_selector("text=Email hoặc mật khẩu không chính xác", timeout=5_000)
        audit_issues, _ = run_dom_audit(page)
        issues.extend([f"/login: {x}" for x in audit_issues])
        if screenshots_dir is not None:
            save_screenshot(page, screenshots_dir, "interactive_login_error_no_oidc", 375, 812, full_page=True)

        # /register created success state
        page.goto(f"{base_url}/register", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        page.fill('input[placeholder="Siêu thị A"]', "Cửa Hàng Cà Phê Demo")
        page.fill('input[type="email"]', "new-merchant@demo.vn")
        page.fill('input[type="password"]', "StrongPass123!")
        page.click('button[type="submit"]')
        page.wait_for_selector("text=Đăng ký thành công!", timeout=5_000)
        audit_issues_reg, _ = run_dom_audit(page)
        issues.extend([f"/register: {x}" for x in audit_issues_reg])
        if screenshots_dir is not None:
            save_screenshot(page, screenshots_dir, "interactive_register_created", 375, 812, full_page=True)

        # /onboarding/google missing sessionStorage fallback
        page.goto(f"{base_url}/onboarding/google", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        page.wait_for_selector("text=Phiên Google OIDC không tồn tại", timeout=5_000)
        audit_issues_ob, _ = run_dom_audit(page)
        issues.extend([f"/onboarding/google: {x}" for x in audit_issues_ob])

        if page_errors:
            issues.extend([f"pageerror: {e}" for e in page_errors])
        results.append(CheckResult(name="conditional:auth_fallbacks", viewport="375x812", passed=len(issues) == 0, issues=issues))
    except Exception as exc:
        issues.append(f"exception: {exc}")
        results.append(CheckResult(name="conditional:auth_fallbacks", viewport="375x812", passed=False, issues=issues))
    finally:
        ctx.close()

    # 9. Regression: Authenticated / at 320x640 ("Vào cổng doanh nghiệp" vs BrandMark)
    cfg = MockConfig()
    ctx, page, page_errors = create_context(browser, 320, 640, cfg, auth_state=MERCHANT_AUTH_STATE)
    issues = []
    try:
        page.goto(f"{base_url}/", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        page.wait_for_selector("text=Vào cổng doanh nghiệp", timeout=5_000)
        audit_issues, _ = run_dom_audit(page)
        issues.extend(audit_issues)
        if screenshots_dir is not None:
            save_screenshot(page, screenshots_dir, "regression_home_auth_320x640", 320, 640, full_page=False)
        if page_errors:
            issues.extend([f"pageerror: {e}" for e in page_errors])
        results.append(CheckResult(name="regression:home_authenticated_320x640", viewport="320x640", passed=len(issues) == 0, issues=issues))
    except Exception as exc:
        issues.append(f"exception: {exc}")
        results.append(CheckResult(name="regression:home_authenticated_320x640", viewport="320x640", passed=False, issues=issues))
    finally:
        ctx.close()

    # 10. Regression: Explicit BrandMark @ 375x812 & Admin table hit-test at 768x1024 / 1024x768
    for route, auth in [("/merchant", MERCHANT_AUTH_STATE), ("/admin", ADMIN_AUTH_STATE)]:
        cfg = MockConfig()
        ctx, page, page_errors = create_context(browser, 375, 812, cfg, auth_state=auth)
        issues = []
        try:
            page.goto(f"{base_url}{route}", wait_until="domcontentloaded", timeout=20_000)
            wait_for_page_ready(page)
            bm = page.evaluate(
                """() => {
                  const el = document.querySelector('.portal-topbar .topbar-left .brand .brand-mark');
                  if (!el) return { ok: false, reason: 'missing_brand_mark' };
                  const s = getComputedStyle(el);
                  const r = el.getBoundingClientRect();
                  if (s.display === 'none' || s.visibility === 'hidden' || r.width < 24 || r.height < 24) {
                    return { ok: false, reason: `brand_mark_invalid: display=${s.display} vis=${s.visibility} size=${r.width}x${r.height}` };
                  }
                  return { ok: true };
                }"""
            )
            if not bm.get("ok"):
                issues.append(str(bm.get("reason")))
            if page_errors:
                issues.extend([f"pageerror: {e}" for e in page_errors])
            results.append(CheckResult(name=f"regression:topbar_brand_mark:{route}", viewport="375x812", passed=len(issues) == 0, issues=issues))
        except Exception as exc:
            issues.append(f"exception: {exc}")
            results.append(CheckResult(name=f"regression:topbar_brand_mark:{route}", viewport="375x812", passed=False, issues=issues))
        finally:
            ctx.close()

    for vw, vh in [(768, 1024), (1024, 768)]:
        for route in ["/admin/tenants", "/admin"]:
            cfg = MockConfig()
            ctx, page, page_errors = create_context(browser, vw, vh, cfg, auth_state=ADMIN_AUTH_STATE)
            issues = []
            try:
                page.goto(f"{base_url}{route}", wait_until="domcontentloaded", timeout=20_000)
                wait_for_page_ready(page)
                audit_issues, _ = run_dom_audit(page)
                issues.extend(audit_issues)
                if page_errors:
                    issues.extend([f"pageerror: {e}" for e in page_errors])
                results.append(CheckResult(name=f"regression:table_hittest:{route}", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
            except Exception as exc:
                issues.append(f"exception: {exc}")
                results.append(CheckResult(name=f"regression:table_hittest:{route}", viewport=f"{vw}x{vh}", passed=False, issues=issues))
            finally:
                ctx.close()

    # 11. Interactive: Authenticated Customer PWA (/c/highlands-demo) at mobile & desktop
    for vw, vh in [(375, 812), (1440, 900)]:
        cfg = MockConfig()
        ctx, page, page_errors = create_context(browser, vw, vh, cfg, auth_state=None)
        customer_session = {
            "token": "mock-customer-jwt",
            "customer": {
                "accountId": "cacc_demo_01",
                "customerId": "+84901234567",
                "phone": "+84901234567",
                "displayName": "Minh Nguyễn",
            },
        }
        ctx.add_init_script(
            f"window.localStorage.setItem('octapoint.customer.session.highlands-demo', {json.dumps(json.dumps(customer_session))});"
        )
        issues = []
        try:
            page.goto(f"{base_url}/c/highlands-demo", wait_until="domcontentloaded", timeout=20_000)
            wait_for_page_ready(page)
            page.wait_for_selector("text=Highlands Coffee Demo", timeout=5_000)
            audit_issues, _ = run_dom_audit(page)
            issues.extend(audit_issues)
            if page_errors:
                issues.extend([f"pageerror: {e}" for e in page_errors])
            results.append(CheckResult(name="interactive:customer_pwa_authenticated", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
        except Exception as exc:
            issues.append(f"exception: {exc}")
            results.append(CheckResult(name="interactive:customer_pwa_authenticated", viewport=f"{vw}x{vh}", passed=False, issues=issues))
        finally:
            ctx.close()

    # 12. Interactive: Mobile heads-up floating toast on /merchant/rewards when scrolled down
    cfg = MockConfig()
    ctx, page, page_errors = create_context(browser, 375, 812, cfg, auth_state=MERCHANT_AUTH_STATE)
    issues = []
    try:
        page.goto(f"{base_url}/merchant/rewards", wait_until="domcontentloaded", timeout=20_000)
        wait_for_page_ready(page)
        page.evaluate("window.scrollTo(0, document.body.scrollHeight)")
        page.wait_for_timeout(120)
        page.click('button:has-text("Xác nhận đổi")')
        toast_item = page.locator('[data-toast-item="true"]').first
        toast_item.wait_for(state="visible", timeout=5_000)
        toast_box = page.evaluate(
            """() => {
              const el = document.querySelector('[data-toast-item="true"]');
              if (!el) return { ok: false, reason: 'missing_toast_item' };
              const r = el.getBoundingClientRect();
              const docEl = document.documentElement;
              if (r.top < 56 || r.left < 8 || r.right > window.innerWidth - 8) {
                return { ok: false, reason: `toast_bounds_invalid: top=${r.top.toFixed(1)} left=${r.left.toFixed(1)} right=${r.right.toFixed(1)}` };
              }
              if (docEl.scrollWidth > docEl.clientWidth + 1) {
                return { ok: false, reason: `toast_caused_overflow_x: ${docEl.scrollWidth}>${docEl.clientWidth}` };
              }
              return { ok: true };
            }"""
        )
        if not toast_box.get("ok"):
            issues.append(str(toast_box.get("reason")))
        page.locator('[data-toast-item="true"] button[aria-label="Đóng thông báo"]').first.click()
        page.wait_for_timeout(150)
        if page.locator('[data-toast-item="true"]').count() != 0:
            issues.append("toast_did_not_dismiss_on_click")
        if page_errors:
            issues.extend([f"pageerror: {e}" for e in page_errors])
        results.append(CheckResult(name="interactive:mobile_toast_feedback", viewport="375x812", passed=len(issues) == 0, issues=issues))
    except Exception as exc:
        issues.append(f"exception: {exc}")
        results.append(CheckResult(name="interactive:mobile_toast_feedback", viewport="375x812", passed=False, issues=issues))
    finally:
        ctx.close()

    # 13. Interactive: Bottom-right refresh button below main header on both mobile & desktop
    for vw, vh in [(375, 812), (1440, 900)]:
        for route, auth in [
            ("/admin/tenants", ADMIN_AUTH_STATE),
            ("/admin/billing", ADMIN_AUTH_STATE),
            ("/merchant/billing", MERCHANT_AUTH_STATE),
            ("/merchant/history", MERCHANT_AUTH_STATE),
        ]:
            cfg = MockConfig()
            ctx, page, page_errors = create_context(browser, vw, vh, cfg, auth_state=auth)
            issues = []
            try:
                page.goto(f"{base_url}{route}", wait_until="domcontentloaded", timeout=20_000)
                wait_for_page_ready(page)
                check = page.evaluate(
                    """() => {
                      const btn = document.querySelector('[data-refresh-button="true"]');
                      const h1 = document.querySelector('.portal-main h1');
                      if (!btn || !h1) return { ok: false, reason: 'missing_refresh_or_h1' };
                      const s = getComputedStyle(btn);
                      if (s.display === 'none' || s.position === 'fixed') {
                        return { ok: false, reason: `invalid_refresh_style: display=${s.display} pos=${s.position}` };
                      }
                      const r = btn.getBoundingClientRect();
                      const hr = h1.getBoundingClientRect();
                      if (r.height < 38) {
                        return { ok: false, reason: `refresh_too_short: ${r.height.toFixed(1)}` };
                      }
                      if (r.left <= window.innerWidth / 2 || r.right > window.innerWidth - 8) {
                        return { ok: false, reason: `refresh_not_bottom_right: left=${r.left.toFixed(1)} right=${r.right.toFixed(1)} vw=${window.innerWidth}` };
                      }
                      if (r.top < hr.bottom - 4) {
                        return { ok: false, reason: `refresh_not_below_h1: btnTop=${r.top.toFixed(1)} h1Bottom=${hr.bottom.toFixed(1)}` };
                      }
                      return { ok: true };
                    }"""
                )
                if not check.get("ok"):
                    issues.append(str(check.get("reason")))
                page.locator('[data-refresh-button="true"]').click()
                page.wait_for_timeout(120)
                if page_errors:
                    issues.extend([f"pageerror: {e}" for e in page_errors])
                results.append(CheckResult(name=f"interactive:bottom_right_header_refresh_button:{route}", viewport=f"{vw}x{vh}", passed=len(issues) == 0, issues=issues))
            except Exception as exc:
                issues.append(f"exception: {exc}")
                results.append(CheckResult(name=f"interactive:bottom_right_header_refresh_button:{route}", viewport=f"{vw}x{vh}", passed=False, issues=issues))
            finally:
                ctx.close()

    return results


def wait_for_server(url: str, timeout_s: float = 30.0) -> None:
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    deadline = time.monotonic() + timeout_s
    last_err: Exception | None = None
    while time.monotonic() < deadline:
        try:
            with opener.open(url, timeout=2.0) as resp:
                if resp.status < 500:
                    return
        except Exception as err:
            last_err = err
        time.sleep(0.35)
    raise RuntimeError(f"Server at {url} did not become ready within {timeout_s}s: {last_err}")


def is_port_open(port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(0.5)
        return s.connect_ex(("127.0.0.1", port)) == 0


def start_next_server(port: int) -> subprocess.Popen[bytes]:
    if is_port_open(port):
        raise RuntimeError(f"Port {port} is already in use; pass --base-url or a free --port.")
    npm_cmd = "npm.cmd" if os.name == "nt" else "npm"
    proc = subprocess.Popen(
        [npm_cmd, "run", "start", "--", "-p", str(port), "-H", "127.0.0.1"],
        cwd=str(FRONTEND_DIR),
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    try:
        wait_for_server(f"http://127.0.0.1:{port}/", timeout_s=35.0)
    except Exception:
        stop_server(proc)
        raise
    return proc


def stop_server(proc: subprocess.Popen[Any] | None) -> None:
    if proc is None or proc.poll() is not None:
        return
    if os.name == "nt":
        subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)], capture_output=True)
    else:
        proc.terminate()
        try:
            proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            proc.kill()


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Verify OctaPoint responsive layout across 26 routes × 4 viewports.")
    parser.add_argument("--base-url", default=None, help="Existing server base URL (e.g. http://127.0.0.1:3100). If omitted, starts `npm run start -- -p <port>`.")
    parser.add_argument("--port", type=int, default=3100, help="Port for auto-started Next.js server (default: 3100).")
    parser.add_argument("--screenshots-dir", default=None, help="Optional directory to store verification screenshots.")
    parser.add_argument("--capture-all", action="store_true", help="Capture screenshots for all 26 routes × 4 viewports (default: representative routes + failures).")
    parser.add_argument("--json-out", default=None, help="Optional path to write full JSON results.")
    parser.add_argument("--workers", type=int, default=5, help="Parallel Playwright worker threads (default: 5; 1 disables parallelism).")
    parser.add_argument("--headed", action="store_true", help="Launch Chromium in headed mode.")
    return parser.parse_args()


def _run_viewport_worker(vw: int, vh: int, base_url: str, screenshots_dir: Path | None, capture_all: bool, headed: bool) -> list[CheckResult]:
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=not headed)
        try:
            return verify_viewport_routes(browser, vw, vh, base_url, screenshots_dir, capture_all)
        finally:
            browser.close()


def _run_interactive_worker(base_url: str, screenshots_dir: Path | None, headed: bool) -> list[CheckResult]:
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=not headed)
        try:
            return verify_interactive_and_conditional_states(browser, base_url, screenshots_dir)
        finally:
            browser.close()


def main() -> int:
    args = parse_args()
    screenshots_dir = Path(args.screenshots_dir) if args.screenshots_dir else None
    server_proc: subprocess.Popen[str] | None = None
    base_url = args.base_url.rstrip("/") if args.base_url else f"http://127.0.0.1:{args.port}"
    workers = max(1, int(args.workers))

    try:
        if not args.base_url:
            server_proc = start_next_server(args.port)

        if workers == 1 or args.headed:
            with sync_playwright() as p:
                browser = p.chromium.launch(headless=not args.headed)
                try:
                    route_results = verify_all_routes(browser, base_url, screenshots_dir, args.capture_all)
                    interactive_results = verify_interactive_and_conditional_states(browser, base_url, screenshots_dir)
                finally:
                    browser.close()
        else:
            with ThreadPoolExecutor(max_workers=workers) as pool:
                vp_futures = [
                    pool.submit(_run_viewport_worker, vw, vh, base_url, screenshots_dir, args.capture_all, False)
                    for vw, vh in VIEWPORTS
                ]
                interactive_future = pool.submit(_run_interactive_worker, base_url, screenshots_dir, False)
                route_results = []
                for f in vp_futures:
                    route_results.extend(f.result())
                interactive_results = interactive_future.result()

        all_results = route_results + interactive_results
        passed = sum(1 for r in all_results if r.passed)
        failed = [r for r in all_results if not r.passed]

        summary = {
            "totalChecks": len(all_results),
            "routeChecks": len(route_results),
            "interactiveChecks": len(interactive_results),
            "passed": passed,
            "failedCount": len(failed),
            "failures": [
                {"name": r.name, "viewport": r.viewport, "issues": r.issues}
                for r in failed
            ],
            "results": [
                {"name": r.name, "viewport": r.viewport, "passed": r.passed, "issues": r.issues, "metrics": r.metrics}
                for r in all_results
            ],
        }

        if args.json_out:
            out_path = Path(args.json_out)
            out_path.parent.mkdir(parents=True, exist_ok=True)
            out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

        print(f"Responsive Layout Verification: {passed}/{len(all_results)} checks passed "
              f"({len(route_results)} route×viewport + {len(interactive_results)} interactive/conditional).")
        if failed:
            print(f"FAILED CHECKS ({len(failed)}):")
            for r in failed:
                print(f"  - [{r.viewport}] {r.name}:")
                for issue in r.issues:
                    print(f"      * {issue}")
            return 1
        return 0
    finally:
        stop_server(server_proc)


if __name__ == "__main__":
    sys.exit(main())
