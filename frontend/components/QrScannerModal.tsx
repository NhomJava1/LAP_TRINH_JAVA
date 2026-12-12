'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import jsQR from 'jsqr';
import { Camera, ImageUp, RefreshCw, X } from 'lucide-react';

type QrScannerModalProps = {
  open: boolean;
  title: string;
  hint?: string;
  onDetected: (rawValue: string) => void;
  onClose: () => void;
};

function decodeCanvasWithJsQr(
  canvas: HTMLCanvasElement,
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  attempts: 'dontInvert' | 'attemptBoth',
): string | null {
  canvas.width = width;
  canvas.height = height;
  const imageData = ctx.getImageData(0, 0, width, height);
  const code = jsQR(imageData.data, width, height, { inversionAttempts: attempts });
  return code?.data?.trim() || null;
}

export function QrScannerModal({
  open,
  title,
  hint,
  onDetected,
  onClose,
}: QrScannerModalProps) {
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const detectedRef = useRef(false);

  const [cameraState, setCameraState] = useState<
    'starting' | 'active' | 'insecure_context' | 'unavailable'
  >('starting');
  const [cameraError, setCameraError] = useState<string | null>(null);
  const [decodingPhoto, setDecodingPhoto] = useState(false);

  const stopCamera = useCallback(() => {
    if (streamRef.current) {
      for (const track of streamRef.current.getTracks()) {
        track.stop();
      }
      streamRef.current = null;
    }
    if (videoRef.current) {
      videoRef.current.srcObject = null;
    }
  }, []);

  const handleSuccess = useCallback(
    (rawValue: string) => {
      if (detectedRef.current) return;
      detectedRef.current = true;
      stopCamera();
      onDetected(rawValue);
      onClose();
    },
    [onDetected, onClose, stopCamera],
  );

  useEffect(() => {
    if (!open) {
      stopCamera();
      detectedRef.current = false;
      return;
    }

    detectedRef.current = false;
    let cancelled = false;
    let rafId: number | null = null;
    let lastScanAt = 0;

    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        stopCamera();
        onClose();
      }
    };
    window.addEventListener('keydown', onKeyDown);

    const startCamera = async () => {
      if (typeof window === 'undefined') return;
      if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
        setCameraState(!window.isSecureContext ? 'insecure_context' : 'unavailable');
        setCameraError(
          !window.isSecureContext
            ? 'Trình duyệt yêu cầu kết nối HTTPS để bật camera trực tiếp. Bạn có thể bật HTTPS (ví dụ Tailscale Serve) hoặc dùng nút chụp/tải ảnh mã QR bên dưới.'
            : 'Thiết bị hoặc trình duyệt chưa hỗ trợ truy cập camera trực tiếp. Bạn vẫn có thể chụp hoặc chọn ảnh mã QR.',
        );
        return;
      }

      setCameraState('starting');
      setCameraError(null);
      try {
        const stream = await navigator.mediaDevices.getUserMedia({
          video: {
            facingMode: { ideal: 'environment' },
            width: { ideal: 1280 },
            height: { ideal: 720 },
          },
          audio: false,
        });
        if (cancelled) {
          for (const track of stream.getTracks()) track.stop();
          return;
        }
        streamRef.current = stream;
        const video = videoRef.current;
        if (video) {
          video.srcObject = stream;
          await video.play();
        }
        setCameraState('active');

        const scanFrame = (timestamp: number) => {
          if (cancelled || detectedRef.current) return;
          if (timestamp - lastScanAt >= 110) {
            lastScanAt = timestamp;
            const v = videoRef.current;
            const c = canvasRef.current;
            if (v && c && v.readyState >= HTMLMediaElement.HAVE_ENOUGH_DATA && v.videoWidth > 0 && v.videoHeight > 0) {
              const ctx = c.getContext('2d', { willReadFrequently: true });
              if (ctx) {
                c.width = v.videoWidth;
                c.height = v.videoHeight;
                ctx.drawImage(v, 0, 0, c.width, c.height);
                const imgData = ctx.getImageData(0, 0, c.width, c.height);
                const code = jsQR(imgData.data, c.width, c.height, {
                  inversionAttempts: 'dontInvert',
                });
                if (code?.data) {
                  handleSuccess(code.data);
                  return;
                }
              }
            }
          }
          rafId = window.requestAnimationFrame(scanFrame);
        };
        rafId = window.requestAnimationFrame(scanFrame);
      } catch (err) {
        if (cancelled) return;
        setCameraState('unavailable');
        const msg = err instanceof Error ? err.message : '';
        if (msg.toLowerCase().includes('permission') || msg.toLowerCase().includes('denied') || msg.toLowerCase().includes('notallowed')) {
          setCameraError('Quyền camera bị từ chối. Vui lòng cấp quyền camera hoặc dùng nút chụp ảnh QR bên dưới.');
        } else {
          setCameraError('Không mở được camera trên thiết bị này. Hãy thử chụp hoặc chọn ảnh mã QR bên dưới.');
        }
      }
    };

    const startTimer = window.setTimeout(() => void startCamera(), 0);

    return () => {
      cancelled = true;
      window.clearTimeout(startTimer);
      window.removeEventListener('keydown', onKeyDown);
      if (rafId !== null) window.cancelAnimationFrame(rafId);
      stopCamera();
    };
  }, [open, onClose, handleSuccess, stopCamera]);

  const handlePhotoSelected = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;

    setDecodingPhoto(true);
    setCameraError(null);
    try {
      const bitmap = await createImageBitmap(file);
      const maxDim = 1280;
      const scale = Math.min(1, maxDim / Math.max(bitmap.width, bitmap.height));
      const targetW = Math.max(1, Math.round(bitmap.width * scale));
      const targetH = Math.max(1, Math.round(bitmap.height * scale));

      const canvas = document.createElement('canvas');
      canvas.width = targetW;
      canvas.height = targetH;
      const ctx = canvas.getContext('2d', { willReadFrequently: true });
      if (!ctx) {
        setCameraError('Trình duyệt không hỗ trợ canvas để đọc ảnh QR.');
        return;
      }
      ctx.drawImage(bitmap, 0, 0, targetW, targetH);
      bitmap.close();

      const decoded =
        decodeCanvasWithJsQr(canvas, ctx, targetW, targetH, 'attemptBoth');
      if (decoded) {
        handleSuccess(decoded);
        return;
      }
      setCameraError('Không nhận diện được mã QR trong ảnh vừa chọn. Hãy chụp gần, rõ nét và đủ sáng hơn.');
    } catch {
      setCameraError('Không đọc được tệp ảnh đã chọn.');
    } finally {
      setDecodingPhoto(false);
    }
  };

  if (!open) return null;

  return (
    <div
      role="presentation"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget) {
          stopCamera();
          onClose();
        }
      }}
      className="fixed inset-0 z-50 flex items-end justify-center bg-slate-950/70 p-0 sm:items-center sm:p-4"
    >
      <section
        role="dialog"
        aria-modal="true"
        aria-labelledby="qr-scanner-title"
        className="w-full max-w-md overflow-hidden rounded-t-2xl bg-white shadow-2xl sm:rounded-2xl"
      >
        <div className="flex items-center justify-between gap-3 border-b border-slate-200 px-4 py-3.5 sm:px-5">
          <div className="min-w-0">
            <h2 id="qr-scanner-title" className="truncate text-base font-bold text-slate-950">
              {title}
            </h2>
            {hint && <p className="mt-0.5 text-xs text-slate-600">{hint}</p>}
          </div>
          <button
            type="button"
            onClick={() => {
              stopCamera();
              onClose();
            }}
            aria-label="Đóng trình quét QR"
            className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-slate-200 text-slate-600 hover:bg-slate-50"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-4 p-4 sm:p-5">
          <div className="relative aspect-[4/3] w-full overflow-hidden rounded-xl bg-slate-900">
            <video
              ref={videoRef}
              playsInline
              muted
              autoPlay
              className={`h-full w-full object-cover ${cameraState === 'active' ? 'block' : 'hidden'}`}
            />
            {cameraState === 'active' && (
              <div className="pointer-events-none absolute inset-0 flex items-center justify-center">
                <div className="h-48 w-48 rounded-2xl border-2 border-teal-400/90 shadow-[0_0_0_9999px_rgba(15,23,42,0.35)]" />
              </div>
            )}
            {cameraState === 'starting' && (
              <div className="flex h-full flex-col items-center justify-center gap-2 p-6 text-center text-sm text-slate-300">
                <RefreshCw className="h-6 w-6 animate-spin text-teal-400" />
                <span>Đang bật camera sau…</span>
              </div>
            )}
            {(cameraState === 'insecure_context' || cameraState === 'unavailable') && (
              <div className="flex h-full flex-col items-center justify-center gap-2 p-5 text-center text-slate-200">
                <Camera className="h-8 w-8 text-slate-400" />
                <p className="text-sm font-semibold">Camera trực tiếp chưa sẵn sàng</p>
                <p className="max-w-xs text-xs leading-relaxed text-slate-300">
                  {cameraError ?? 'Sử dụng nút bên dưới để chụp ảnh hoặc tải ảnh mã QR lên.'}
                </p>
              </div>
            )}
          </div>

          <canvas ref={canvasRef} className="hidden" />

          {cameraError && cameraState === 'active' && (
            <div role="alert" className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
              {cameraError}
            </div>
          )}

          {cameraError && cameraState !== 'active' && (
            <div role="status" className="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs text-slate-700">
              {cameraError}
            </div>
          )}

          <input
            ref={fileInputRef}
            type="file"
            accept="image/*"
            capture="environment"
            onChange={(e) => void handlePhotoSelected(e)}
            className="hidden"
          />

          <div className="flex flex-col gap-2 sm:flex-row">
            <button
              type="button"
              disabled={decodingPhoto}
              onClick={() => fileInputRef.current?.click()}
              className="inline-flex flex-1 items-center justify-center gap-2 rounded-lg bg-teal-700 px-4 py-2.5 text-sm font-semibold text-white hover:bg-teal-800 disabled:opacity-60"
            >
              <ImageUp className="h-4 w-4" />
              <span>{decodingPhoto ? 'Đang đọc mã QR…' : 'Chụp ảnh / Chọn ảnh QR'}</span>
            </button>
            <button
              type="button"
              onClick={() => {
                stopCamera();
                onClose();
              }}
              className="inline-flex items-center justify-center rounded-lg border border-slate-300 px-4 py-2.5 text-sm font-semibold text-slate-700 hover:bg-slate-50"
            >
              Đóng
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}
