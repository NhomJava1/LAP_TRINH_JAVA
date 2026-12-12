import { NextResponse } from 'next/server';
import { API_BASE } from '@/lib/customerApi';
import { DEFAULT_BRAND_COLOR, sanitizeBrandColor } from '@/features/customer/contracts.mjs';

export const dynamic = 'force-dynamic';

interface StorefrontSummary {
  tenant?: {
    name?: string;
    slug?: string;
    brandColor?: string | null;
  };
}

export async function GET(
  _request: Request,
  context: { params: Promise<{ tenantSlug: string }> },
) {
  const { tenantSlug } = await context.params;
  const safeSlug = encodeURIComponent(tenantSlug);
  let tenantName = 'Thẻ Thành Viên';
  let brandColor = DEFAULT_BRAND_COLOR;

  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 2500);
    const res = await fetch(`${API_BASE}/api/public/c/${safeSlug}`, {
      cache: 'no-store',
      signal: controller.signal,
    });
    clearTimeout(timer);

    if (res.ok) {
      const data = (await res.json()) as StorefrontSummary;
      if (data?.tenant?.name) {
        tenantName = data.tenant.name;
      }
      brandColor = sanitizeBrandColor(data?.tenant?.brandColor);
    }
  } catch {
    // Fallback to default consumer manifest when store metadata is temporarily unavailable
  }

  const shortName = tenantName.length > 14 ? `${tenantName.slice(0, 13)}…` : tenantName;

  const manifest = {
    name: `${tenantName} — Thẻ Thành Viên`,
    short_name: shortName,
    description: `Tích điểm và đổi ưu đãi thành viên tại ${tenantName}`,
    start_url: `/c/${safeSlug}`,
    scope: `/c/${safeSlug}`,
    display: 'standalone',
    orientation: 'portrait',
    background_color: '#f4f7f6',
    theme_color: brandColor,
    icons: [
      {
        src: '/icon.svg',
        sizes: 'any',
        type: 'image/svg+xml',
        purpose: 'any',
      },
    ],
  };

  return NextResponse.json(manifest, {
    headers: {
      'Content-Type': 'application/manifest+json; charset=utf-8',
      'Cache-Control': 'no-store',
    },
  });
}
