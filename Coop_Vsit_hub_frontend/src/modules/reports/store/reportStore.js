import { create } from 'zustand';
import { toast } from 'sonner';
import reportApi from '../api/reportApi';

export const DEFAULT_REPORT_FILTERS = {
  search: '',
  startDate: '',
  endDate: '',
  dateBasis: 'VISIT', // 'VISIT' | 'CREATED'
  department: '',
  room: '',
  engagementType: '',
  status: '',
};

// Only the latest request may update the table, so a slow response can't overwrite newer filters
let latestRequest = 0;

export const useReportStore = create((set, get) => ({
  summary: null,
  reportItems: [],
  page: 0,
  size: 10,
  totalPages: 1,
  totalElements: 0,
  isLoading: false,
  isExporting: false,
  error: null,

  // Applied filters: the table, summary, and exports all use these
  filters: DEFAULT_REPORT_FILTERS,
  filterOptions: { departments: [], rooms: [] },

  activeTab: 'detailed', // 'detailed' | 'rooms' | 'financials'

  applyFilters: (filters) => {
    set({ filters, page: 0 });
    return get().fetchReportData();
  },
  setActiveTab: (tab) => set({ activeTab: tab }),
  setPage: (page) => {
    set({ page });
    get().fetchDetailedReport();
  },

  buildParams: () => {
    const { startDate, endDate, dateBasis, ...rest } = get().filters;
    const params = {};
    if (startDate) params.startDate = new Date(`${startDate}T00:00:00`).toISOString();
    if (endDate) params.endDate = new Date(`${endDate}T23:59:59.999`).toISOString();
    if (startDate || endDate) params.dateBasis = dateBasis;
    Object.entries(rest).forEach(([key, value]) => {
      if (value.trim()) params[key] = value.trim();
    });
    return params;
  },

  fetchFilterOptions: async () => {
    try {
      set({ filterOptions: await reportApi.getFilterOptions() });
    } catch {
      toast.error('Failed to load report filter options.');
    }
  },

  fetchReportData: async () => {
    const request = ++latestRequest;
    set({ isLoading: true, error: null });
    const { page, size } = get();
    const filterParams = get().buildParams();

    try {
      const [summaryData, tableData] = await Promise.all([
        reportApi.getSummary(filterParams),
        reportApi.getDetailedReport({ page, size, ...filterParams }),
      ]);
      if (request !== latestRequest) return;

      set({
        summary: summaryData,
        reportItems: tableData.content || [],
        totalPages: tableData.totalPages || 1,
        totalElements: tableData.totalElements || 0,
        isLoading: false,
      });
    } catch (err) {
      if (request !== latestRequest) return;
      const msg = err.response?.data?.message || 'Failed to fetch report data.';
      set({ error: msg, isLoading: false });
      toast.error(msg);
    }
  },

  fetchDetailedReport: async () => {
    const request = ++latestRequest;
    const { page, size } = get();
    const params = { page, size, ...get().buildParams() };

    try {
      const tableData = await reportApi.getDetailedReport(params);
      if (request !== latestRequest) return;
      set({
        reportItems: tableData.content || [],
        totalPages: tableData.totalPages || 1,
        totalElements: tableData.totalElements || 0,
        isLoading: false,
      });
    } catch (err) {
      if (request !== latestRequest) return;
      set({ isLoading: false });
      toast.error('Failed to load visitor report page.');
    }
  },

  exportCsv: async () => {
    const params = get().buildParams();

    set({ isExporting: true });
    try {
      await reportApi.exportCsv(params);
      toast.success('CSV Report downloaded successfully!');
    } catch (err) {
      const msg = err.message || err.response?.data?.message || 'Failed to export CSV report.';
      toast.error(msg);
    } finally {
      set({ isExporting: false });
    }
  },

  exportExcel: async () => {
    const params = get().buildParams();

    set({ isExporting: true });
    try {
      await reportApi.exportExcel(params);
      toast.success('Excel Spreadsheet downloaded successfully!');
    } catch (err) {
      const msg = err.message || err.response?.data?.message || 'Failed to export Excel report.';
      toast.error(msg);
    } finally {
      set({ isExporting: false });
    }
  },

  exportPdf: async () => {
    const params = get().buildParams();

    set({ isExporting: true });
    try {
      await reportApi.exportPdf(params);
      toast.success('Executive PDF Report downloaded successfully!');
    } catch (err) {
      const msg = err.message || err.response?.data?.message || 'Failed to export PDF report.';
      toast.error(msg);
    } finally {
      set({ isExporting: false });
    }
  },
}));

export default useReportStore;
