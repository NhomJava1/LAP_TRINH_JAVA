import { create } from 'zustand';
import {
  TOAST_DURATION_MS,
  dismissToastItem,
  pushToastItem,
} from '@/features/ui/toastContracts.mjs';

export type ToastTone = 'success' | 'error' | 'warning' | 'info';

export interface ToastItem {
  id: string;
  tone: ToastTone;
  message: string;
  createdAt: number;
  durationMs: number;
}

interface ToastState {
  toasts: ToastItem[];
  pushToast: (input: { tone: ToastTone; message: string; durationMs?: number }) => string;
  dismissToast: (id: string) => void;
  clearToasts: () => void;
}

let toastSequence = 0;

function nextToastId(): string {
  toastSequence += 1;
  return `toast_${Date.now()}_${toastSequence}`;
}

export const useToastStore = create<ToastState>((set) => ({
  toasts: [],
  pushToast: ({ tone, message, durationMs }) => {
    const cleanMessage = message.trim();
    const id = nextToastId();
    const duration =
      typeof durationMs === 'number' && durationMs > 0
        ? durationMs
        : (TOAST_DURATION_MS[tone] ?? TOAST_DURATION_MS.info);
    const item: ToastItem = {
      id,
      tone,
      message: cleanMessage,
      createdAt: Date.now(),
      durationMs: duration,
    };
    set((state) => ({
      toasts: pushToastItem(state.toasts, item),
    }));
    return id;
  },
  dismissToast: (id) =>
    set((state) => ({
      toasts: dismissToastItem(state.toasts, id),
    })),
  clearToasts: () => set({ toasts: [] }),
}));

export const toast = {
  success: (message: string, durationMs?: number) =>
    useToastStore.getState().pushToast({ tone: 'success', message, durationMs }),
  error: (message: string, durationMs?: number) =>
    useToastStore.getState().pushToast({ tone: 'error', message, durationMs }),
  warning: (message: string, durationMs?: number) =>
    useToastStore.getState().pushToast({ tone: 'warning', message, durationMs }),
  info: (message: string, durationMs?: number) =>
    useToastStore.getState().pushToast({ tone: 'info', message, durationMs }),
};
