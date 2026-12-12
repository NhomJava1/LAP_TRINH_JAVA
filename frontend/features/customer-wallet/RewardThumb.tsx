'use client';

import { useState } from 'react';
import { Gift } from 'lucide-react';

export function RewardThumb({
  imageUrl,
  title,
  brandColor,
}: {
  imageUrl: string | null;
  title: string;
  brandColor: string;
}) {
  const [failed, setFailed] = useState(false);
  const validSrc =
    typeof imageUrl === 'string' && /^(https?:\/\/|\/)/i.test(imageUrl.trim())
      ? imageUrl.trim()
      : null;

  if (validSrc && !failed) {
    return (
      <div className="h-14 w-14 shrink-0 overflow-hidden rounded-2xl border border-slate-100 bg-slate-50">
        {/* eslint-disable-next-line @next/next/no-img-element */}
        <img
          src={validSrc}
          alt={title}
          className="h-full w-full object-cover"
          onError={() => setFailed(true)}
        />
      </div>
    );
  }

  return (
    <div
      className="flex h-14 w-14 shrink-0 items-center justify-center rounded-2xl"
      style={{ backgroundColor: `${brandColor}18`, color: brandColor }}
      aria-hidden="true"
    >
      <Gift className="h-6 w-6" />
    </div>
  );
}
