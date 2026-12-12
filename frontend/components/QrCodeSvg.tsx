'use client';

import { useEffect, useState } from 'react';
import QRCode from 'qrcode';

type QrCodeSvgProps = {
  value: string;
  size?: number;
  className?: string;
  label?: string;
};

export function QrCodeSvg({
  value,
  size = 200,
  className = '',
  label = 'QR code',
}: QrCodeSvgProps) {
  const [svgMarkup, setSvgMarkup] = useState<string>('');

  useEffect(() => {
    let active = true;
    if (!value) {
      return;
    }
    QRCode.toString(value, {
      type: 'svg',
      margin: 1,
      width: size,
      color: {
        dark: '#0f172a',
        light: '#ffffff',
      },
    })
      .then((svg) => {
        if (active) {
          setSvgMarkup(svg);
        }
      })
      .catch(() => {
        if (active) {
          setSvgMarkup('');
        }
      });

    return () => {
      active = false;
    };
  }, [value, size]);

  if (!value || !svgMarkup) {
    return (
      <div
        role="img"
        aria-label={label}
        style={{ width: size, height: size }}
        className={`flex items-center justify-center rounded-xl border border-slate-200 bg-slate-50 text-xs text-slate-400 ${className}`}
      >
        Generating QR...
      </div>
    );
  }

  return (
    <div
      role="img"
      aria-label={label}
      style={{ width: size, height: size }}
      className={`inline-flex items-center justify-center overflow-hidden rounded-xl bg-white p-2 shadow-xs [&_svg]:h-full [&_svg]:w-full ${className}`}
      dangerouslySetInnerHTML={{ __html: svgMarkup }}
    />
  );
}
