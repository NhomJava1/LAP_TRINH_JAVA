'use client';

import Link from 'next/link';
import { ArrowRight } from 'lucide-react';
import { useAuthStore } from '@/store/autoStore';
import { resolveHomeActions } from './homeAuthActions.mjs';

export default function HomeAuthActions() {
  const { token, role, hasHydrated } = useAuthStore();
  const actions = resolveHomeActions({ token, role, hasHydrated });

  return (
    <nav aria-label="Điều hướng chính">
      {actions.map((action) => (
        <Link key={action.href} href={action.href} className={action.className}>
          {action.label}
          {action.showArrow && <ArrowRight size={15} />}
        </Link>
      ))}
    </nav>
  );
}
