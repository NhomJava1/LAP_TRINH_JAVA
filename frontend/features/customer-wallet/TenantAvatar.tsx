'use client';

import { useState } from 'react';
import { getContrastTextColor } from '@/features/customer/contracts.mjs';
import type { PublicTenantDto } from '@/lib/customerApi';

export function TenantAvatar({
  tenant,
  brandColor,
  size = 'md',
}: {
  tenant: PublicTenantDto;
  brandColor: string;
  size?: 'sm' | 'md' | 'lg';
}) {
  const [imgFailed, setImgFailed] = useState(false);
  const logoSrc =
    typeof tenant.logoUrl === 'string' && /^(https?:\/\/|\/)/i.test(tenant.logoUrl.trim())
      ? tenant.logoUrl.trim()
      : null;

  const sizeClass =
    size === 'lg'
      ? 'h-14 w-14 rounded-2xl text-xl'
      : size === 'sm'
        ? 'h-9 w-9 rounded-xl text-sm'
        : 'h-10 w-10 rounded-xl text-base';

  const initial = (tenant.name || 'O').trim().charAt(0).toUpperCase();
  const textColor = getContrastTextColor(brandColor);

  if (logoSrc && !imgFailed) {
    return (
      <div className={`${sizeClass} shrink-0 overflow-hidden border border-white/25 bg-white shadow-xs`}>
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src={logoSrc}
          alt={tenant.name}
          className="h-full w-full object-cover"
          onError={() => setImgFailed(true)}
        />
      </div>
    );
  }

  return (
    <div
      className={`${sizeClass} flex shrink-0 items-center justify-center font-bold shadow-xs`}
      style={{ backgroundColor: brandColor, color: textColor }}
      aria-hidden="true"
    >
      {initial}
    </div>
  );
}
