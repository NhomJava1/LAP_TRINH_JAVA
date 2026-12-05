export function BrandMark({ className = 'brand-mark' }: { className?: string }) {
  return (
    <span className={className} aria-hidden="true">
      <svg viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg">
        <polygon
          points="11.9,6 20.1,6 26,11.9 26,20.1 20.1,26 11.9,26 6,20.1 6,11.9"
          fill="#ffffff"
          fillOpacity="0.12"
          stroke="#e8fff9"
          strokeWidth="2"
          strokeLinejoin="round"
        />
        <path
          d="M16 9L18.2 13.8L23 16L18.2 18.2L16 23L13.8 18.2L9 16L13.8 13.8Z"
          fill="#ffffff"
        />
        <circle cx="16" cy="16" r="1.7" fill="#0d7c6f" />
      </svg>
    </span>
  );
}
