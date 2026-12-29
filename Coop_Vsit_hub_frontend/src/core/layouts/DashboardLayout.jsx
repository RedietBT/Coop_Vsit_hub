import React, { useEffect, useState } from 'react';
import { useLocation } from 'react-router-dom';
import Sidebar from '@/shared/components/navigation/Sidebar';
import Topbar from '@/shared/components/navigation/Topbar';
import Breadcrumbs from '@/shared/components/navigation/Breadcrumbs';
import NotificationDrawer from '@/modules/notifications/components/NotificationDrawer';

export const DashboardLayout = ({ children }) => {
  const [isCollapsed, setIsCollapsed] = useState(() => {
    try {
      return localStorage.getItem('coop_sidebar_collapsed') === 'true';
    } catch {
      return false;
    }
  });

  // Below the lg breakpoint the sidebar is a slide-in menu instead of a fixed column
  const [isMobile, setIsMobile] = useState(() => window.matchMedia('(max-width: 1023px)').matches);
  const [isMenuOpen, setIsMenuOpen] = useState(false);
  const { pathname } = useLocation();

  useEffect(() => {
    const query = window.matchMedia('(max-width: 1023px)');
    const onChange = (e) => setIsMobile(e.matches);
    query.addEventListener('change', onChange);
    return () => query.removeEventListener('change', onChange);
  }, []);

  useEffect(() => setIsMenuOpen(false), [pathname, isMobile]);

  const handleToggleSidebar = () => {
    if (isMobile) {
      setIsMenuOpen((open) => !open);
      return;
    }
    setIsCollapsed((prev) => {
      const next = !prev;
      try {
        localStorage.setItem('coop_sidebar_collapsed', String(next));
      } catch {
        /* ignore */
      }
      return next;
    });
  };

  return (
    <div className="flex h-dvh w-full bg-slate-50 overflow-hidden">
      {/* Role-Aware Left Sidebar */}
      {isMobile && isMenuOpen && (
        <div className="fixed inset-0 z-30 bg-slate-900/40" onClick={() => setIsMenuOpen(false)} aria-hidden="true" />
      )}
      <div
        className={isMobile
          ? `fixed inset-y-0 left-0 z-40 transition-[translate,visibility] duration-300 ${isMenuOpen ? 'visible translate-x-0' : 'invisible -translate-x-full'}`
          : 'shrink-0'}
      >
        <Sidebar isCollapsed={!isMobile && isCollapsed} setIsCollapsed={setIsCollapsed} onToggle={handleToggleSidebar} />
      </div>

      {/* Main App Workspace */}
      <div className="flex-1 flex flex-col min-w-0 overflow-hidden">
        {/* Sticky Topbar */}
        <Topbar isSidebarCollapsed={isMobile ? !isMenuOpen : isCollapsed} onToggleSidebar={handleToggleSidebar} />

        {/* Scrollable Viewport */}
        <main className="flex-1 overflow-y-auto p-3 sm:p-6 lg:p-8 bg-slate-50">
          <div className="max-w-7xl mx-auto">
            <Breadcrumbs />
            {children}
          </div>
        </main>
      </div>

      {/* Global Slide-out Notification Drawer */}
      <NotificationDrawer />
    </div>
  );
};

export default DashboardLayout;
