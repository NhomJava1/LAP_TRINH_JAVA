import Link from 'next/link';
import { ArrowRight, BookOpen, CircleDollarSign, ShieldCheck } from 'lucide-react';

const API_DOCS_URL = `${(process.env.NEXT_PUBLIC_API_URL || 'http://localhost:8080').replace(/\/+$/, '')}/swagger-ui.html`;

export default function Home() {
  return (
    <main className="public-page">
      <header className="public-header">
        <Link href="/" className="brand"><span className="brand-mark">O</span><span>OctaPoint</span></Link>
        <nav aria-label="Điều hướng chính">
          <Link href="/login" className="button button-quiet">Đăng nhập</Link>
          <Link href="/register" className="button button-primary">Tạo tài khoản</Link>
        </nav>
      </header>
      <section className="public-content">
        <div className="public-copy">
          <p className="eyebrow">Quản lý điểm thưởng</p>
          <h1>Một nơi để quản lý tín dụng và điểm thưởng.</h1>
          <p className="lead">Theo dõi giao dịch, cấu hình chương trình khách hàng thân thiết và quản lý hoạt động của doanh nghiệp.</p>
          <div className="public-actions">
            <Link href="/register" className="button button-primary">Đăng ký doanh nghiệp <ArrowRight size={16} /></Link>
            <a href={API_DOCS_URL} target="_blank" rel="noreferrer" className="button button-secondary"><BookOpen size={16} /> Tài liệu API</a>
          </div>
        </div>
        <div className="public-summary" aria-label="Các tính năng chính">
          <div className="summary-row"><span className="summary-icon"><CircleDollarSign size={19} /></span><div><strong>Giao dịch rõ ràng</strong><p>Theo dõi cấp và đổi điểm trong sổ giao dịch.</p></div></div>
          <div className="summary-row"><span className="summary-icon"><ShieldCheck size={19} /></span><div><strong>Quản lý an toàn</strong><p>Phân quyền tài khoản và bảo vệ API doanh nghiệp.</p></div></div>
          <div className="summary-foot"><span className="status-dot" /> Dữ liệu được ghi nhận và đối soát</div>
        </div>
      </section>
      <footer className="public-footer"><span>OctaPoint</span><span>Nền tảng quản lý điểm thưởng cho doanh nghiệp</span></footer>
    </main>
  );
}
