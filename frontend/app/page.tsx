import Link from 'next/link';
import {
  ArrowRight,
  ArrowUpRight,
  BookOpen,
  CircleDollarSign,
  Clock3,
  ShieldCheck,
  Sparkles,
} from 'lucide-react';
import HomeAuthActions from './HomeAuthActions';
import { BrandMark } from '@/components/BrandMark';

const API_DOCS_URL = `${(process.env.NEXT_PUBLIC_API_URL || 'http://localhost:8080').replace(/\/+$/, '')}/swagger-ui.html`;

export default function Home() {
  return (
    <main className="public-page">
      <header className="public-header">
        <Link href="/" className="brand" aria-label="OctaPoint trang chủ">
          <BrandMark />
          <span>OctaPoint</span>
        </Link>
        <HomeAuthActions />
      </header>

      <section className="public-content">
        <div className="public-copy">
          <p className="eyebrow"><span className="eyebrow-mark"><Sparkles size={13} /></span> Tín dụng và điểm thưởng, trong tầm kiểm soát</p>
          <h1>Mỗi điểm thưởng đều có <span>một câu chuyện rõ ràng.</span></h1>
          <p className="lead">
            Vận hành chương trình khách hàng thân thiết với sổ cái minh bạch,
            công cụ dành cho đội ngũ và hạ tầng đối soát trên Sui.
          </p>
          <div className="public-actions">
            <Link href="/register" className="button button-primary">Bắt đầu với doanh nghiệp <ArrowRight size={16} /></Link>
            <a href={API_DOCS_URL} target="_blank" rel="noreferrer" className="button button-secondary"><BookOpen size={16} /> Xem tài liệu API</a>
          </div>
          <div className="hero-assurance"><ShieldCheck size={16} /><span>Phân quyền theo vai trò, dữ liệu theo từng doanh nghiệp</span></div>
        </div>

        <div className="hero-preview" aria-label="Bản xem trước giao diện quản lý điểm thưởng">
          <div className="preview-topline">
            <div className="preview-brand"><span className="preview-mark">O</span><span>Không gian doanh nghiệp</span></div>
            <span className="preview-window-dots" aria-hidden="true"><i /><i /><i /></span>
          </div>
          <div className="preview-content">
            <div className="preview-heading">
              <div><p>Tổng quan</p><h2>Chào buổi sáng</h2></div>
              <span className="preview-period">30 ngày qua <ArrowUpRight size={13} /></span>
            </div>
            <div className="preview-balance">
              <div className="preview-balance-copy"><span>Điểm đang lưu hành</span><strong>1.248.500</strong><small>điểm thưởng <span>+12,8%</span></small></div>
              <div className="balance-orbit" aria-hidden="true"><span /><i /><b /></div>
            </div>
            <div className="preview-chart" aria-label="Biểu đồ điểm thưởng minh họa trong bảy ngày">
              <div className="chart-caption"><span>Phát hành và sử dụng</span><span><i /> Phát hành <i className="chart-redeem" /> Sử dụng</span></div>
              <div className="chart-bars" aria-hidden="true">
                {[42, 58, 48, 72, 62, 86, 68].map((height, index) => (
                  <div className="chart-day" key={index}>
                    <div className="chart-column"><i style={{ height: `${height}%` }} /><b style={{ height: `${Math.max(18, height - 27)}%` }} /></div>
                    <small>{['T2', 'T3', 'T4', 'T5', 'T6', 'T7', 'CN'][index]}</small>
                  </div>
                ))}
              </div>
            </div>
            <div className="preview-activity">
              <div className="activity-title"><span>Hoạt động gần đây</span><span className="demo-label">Dữ liệu minh họa</span></div>
              <div className="activity-row"><span className="activity-icon issue">+</span><span className="activity-name"><strong>Thưởng đơn hàng</strong><small>Ghi nhận điểm</small></span><b>+250</b><span className="activity-status">Đã ghi</span></div>
              <div className="activity-row"><span className="activity-icon redeem">↗</span><span className="activity-name"><strong>Đổi ưu đãi</strong><small>Khách hàng thân thiết</small></span><b>−120</b><span className="activity-status">Đã ghi</span></div>
            </div>
          </div>
        </div>
      </section>

      <section className="value-strip" aria-label="Năng lực nền tảng">
        <div className="value-item"><span className="value-icon"><CircleDollarSign size={19} /></span><div><strong>Sổ cái nhất quán</strong><p>Mỗi lần cộng và đổi điểm đều được truy vết.</p></div></div>
        <div className="value-item"><span className="value-icon"><ShieldCheck size={19} /></span><div><strong>Quản trị có kiểm soát</strong><p>Phân quyền rõ ràng cho chủ doanh nghiệp và nhân viên.</p></div></div>
        <div className="value-item"><span className="value-icon"><Clock3 size={19} /></span><div><strong>Đối soát theo trạng thái</strong><p>Quan sát tiến trình ghi nhận và đối soát giao dịch.</p></div></div>
      </section>

      <footer className="public-footer"><span>© OctaPoint</span><span>Nền tảng quản lý tín dụng và điểm thưởng cho doanh nghiệp</span></footer>
    </main>
  );
}
