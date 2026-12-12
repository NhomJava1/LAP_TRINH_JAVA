import type { Metadata, Viewport } from 'next';
import { API_BASE } from '@/lib/customerApi';

interface StorefrontMetaResponse {
  tenant?: {
    name?: string;
    slug?: string;
  };
}

export const viewport: Viewport = {
  width: 'device-width',
  initialScale: 1,
  viewportFit: 'cover',
};

export async function generateMetadata({
  params,
}: {
  params: Promise<{ tenantSlug: string }>;
}): Promise<Metadata> {
  const { tenantSlug } = await params;
  const safeSlug = encodeURIComponent(tenantSlug);
  let tenantName: string | null = null;

  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 2000);
    const res = await fetch(`${API_BASE}/api/public/c/${safeSlug}`, {
      cache: 'no-store',
      signal: controller.signal,
    });
    clearTimeout(timer);

    if (res.ok) {
      const data = (await res.json()) as StorefrontMetaResponse;
      if (data?.tenant?.name) {
        tenantName = data.tenant.name;
      }
    }
  } catch {
    // Fallback to neutral consumer metadata
  }

  const title = tenantName ? `${tenantName} — Thẻ Thành Viên` : 'Thẻ Thành Viên & Ưu Đãi';
  const description = tenantName
    ? `Tích điểm thành viên và đổi ưu đãi độc quyền tại ${tenantName}.`
    : 'Tích điểm thành viên và đổi ưu đãi nhanh chóng trên điện thoại.';

  return {
    title,
    description,
    manifest: `/c/${safeSlug}/manifest.webmanifest`,
    appleWebApp: {
      capable: true,
      statusBarStyle: 'default',
      title: tenantName || 'Thẻ Thành Viên',
    },
  };
}

export default function CustomerPortalLayout({
  children,
}: Readonly<{ children: React.ReactNode }>) {
  return (
    <div className="min-h-dvh w-full max-w-full overflow-x-hidden bg-[#f4f7f6] text-slate-900">
      {children}
    </div>
  );
}
