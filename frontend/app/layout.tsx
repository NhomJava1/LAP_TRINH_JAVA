import type { Metadata } from "next";
import "./globals.css";
import { ToastViewport } from "@/components/ToastViewport";

export const metadata: Metadata = {
  title: "OctaPoint — Credit-as-a-Service trên Sui Blockchain",
  description: "Nền tảng quản trị điểm thưởng đa tenant, sổ cái PostgreSQL bất biến và đối soát trên Sui Testnet.",
};

export default function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  return (
    <html lang="vi" className="h-full antialiased">
      <body className="min-h-full flex flex-col bg-slate-50 text-slate-900">
        {children}
        <ToastViewport />
      </body>
    </html>
  );
}
