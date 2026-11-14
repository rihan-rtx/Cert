import React, { useState, useEffect } from 'react';
import { Award, ShieldCheck, CreditCard, LayoutTemplate, Search, ArrowLeft, UploadCloud, Mail } from 'lucide-react';
import { TemplateDesigner } from './components/TemplateDesigner';
import { IssuanceDashboard } from './components/IssuanceDashboard';
import { VerificationModal } from './components/VerificationModal';
import { BillingDashboard } from './components/BillingDashboard';
import { EmailDeliveryDashboard } from './components/EmailDeliveryDashboard';
import { templateApi } from './api/templateApi';
import { LayoutDefinition } from './types/template';

export const App: React.FC = () => {
  const [currentView, setCurrentView] = useState<'home' | 'designer' | 'billing' | 'emails'>('home');
  const [certQuery, setCertQuery] = useState('');
  const [showIssuanceModal, setShowIssuanceModal] = useState(false);
  const [activeVerifyId, setActiveVerifyId] = useState<string | null>(null);

  useEffect(() => {
    // Check for ?certId= query param in URL (e.g. /verify?certId=CERT-1234)
    const params = new URLSearchParams(window.location.search);
    const certIdParam = params.get('certId');
    if (certIdParam) {
      setActiveVerifyId(certIdParam);
    }
  }, []);

  const handleVerify = (e: React.FormEvent) => {
    e.preventDefault();
    if (!certQuery.trim()) return;
    setActiveVerifyId(certQuery.trim());
  };

  const handleSaveTemplate = async (
    name: string,
    layout: LayoutDefinition,
    bgFileUrl: string,
    bgType: 'PDF' | 'PNG' | 'JPG'
  ) => {
    await templateApi.createTemplate(name, layout, bgFileUrl, bgType);
    alert('Template version successfully saved and published!');
  };

  const handlePreviewTemplate = async (
    layout: LayoutDefinition,
    bgFileUrl: string,
    bgType: 'PDF' | 'PNG' | 'JPG'
  ): Promise<string> => {
    return templateApi.previewTemplate(layout, bgFileUrl, bgType);
  };

  if (currentView === 'designer') {
    return (
      <div className="relative">
        <button
          onClick={() => setCurrentView('home')}
          className="fixed bottom-6 left-6 z-50 flex items-center space-x-2 bg-slate-900 text-white px-4 py-2.5 rounded-full shadow-xl hover:bg-slate-800 text-sm font-medium transition"
        >
          <ArrowLeft className="w-4 h-4" />
          <span>Exit Designer</span>
        </button>
        <TemplateDesigner
          onSave={handleSaveTemplate}
          onPreview={handlePreviewTemplate}
        />
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 flex flex-col font-sans">
      {/* Top Navigation */}
      <header className="bg-white border-b border-slate-200 sticky top-0 z-50">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 h-16 flex items-center justify-between">
          <div className="flex items-center space-x-3 cursor-pointer" onClick={() => setCurrentView('home')}>
            <div className="p-2 bg-indigo-600 rounded-lg text-white shadow-md shadow-indigo-200">
              <Award className="w-6 h-6" />
            </div>
            <div>
              <span className="font-bold text-xl tracking-tight text-slate-900">CertGen <span className="text-indigo-600">v2</span></span>
              <span className="ml-2 text-xs font-semibold px-2 py-0.5 bg-indigo-50 text-indigo-700 rounded-full border border-indigo-200">Enterprise SaaS</span>
            </div>
          </div>

          <nav className="flex items-center space-x-5">
            <button
              onClick={() => setCurrentView('home')}
              className={`text-sm font-medium transition ${currentView === 'home' ? 'text-indigo-600 font-semibold' : 'text-slate-600 hover:text-indigo-600'}`}
            >
              Verify Certificate
            </button>
            <button
              onClick={() => setCurrentView('designer')}
              className="text-sm font-medium text-slate-600 hover:text-indigo-600 transition inline-flex items-center space-x-1"
            >
              <LayoutTemplate className="w-4 h-4 mr-1 text-indigo-500" />
              <span>Canvas Designer</span>
            </button>
            <button
              onClick={() => setShowIssuanceModal(true)}
              className="text-sm font-medium text-slate-600 hover:text-indigo-600 transition inline-flex items-center space-x-1"
            >
              <UploadCloud className="w-4 h-4 mr-1 text-indigo-500" />
              <span>Bulk Issuance</span>
            </button>
            <button
              onClick={() => setCurrentView('billing')}
              className={`text-sm font-medium transition inline-flex items-center space-x-1 ${
                currentView === 'billing' ? 'text-indigo-600 font-semibold' : 'text-slate-600 hover:text-indigo-600'
              }`}
            >
              <CreditCard className="w-4 h-4 mr-1 text-indigo-500" />
              <span>Wallet & Billing</span>
            </button>
            <button
              onClick={() => setCurrentView('emails')}
              className={`text-sm font-medium transition inline-flex items-center space-x-1 ${
                currentView === 'emails' ? 'text-indigo-600 font-semibold' : 'text-slate-600 hover:text-indigo-600'
              }`}
            >
              <Mail className="w-4 h-4 mr-1 text-indigo-500" />
              <span>Email Delivery</span>
            </button>
            <button
              onClick={() => setShowIssuanceModal(true)}
              className="text-sm font-medium text-white bg-indigo-600 hover:bg-indigo-700 px-4 py-2 rounded-lg transition shadow-sm"
            >
              Issue Certificates
            </button>
          </nav>
        </div>
      </header>

      {/* Main Content Area */}
      {currentView === 'billing' ? (
        <main className="flex-1">
          <BillingDashboard />
        </main>
      ) : currentView === 'emails' ? (
        <main className="flex-1">
          <EmailDeliveryDashboard />
        </main>
      ) : (
        /* Hero & Public Verification Section */
        <main className="flex-1 max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-12 w-full">
        <div className="text-center max-w-3xl mx-auto mb-12">
          <div className="inline-flex items-center space-x-2 px-3 py-1 rounded-full bg-emerald-50 text-emerald-700 text-xs font-semibold border border-emerald-200 mb-4">
            <ShieldCheck className="w-4 h-4" />
            <span>Cryptographically Verified Multi-Tenant Infrastructure</span>
          </div>
          <h1 className="text-4xl font-extrabold tracking-tight text-slate-900 sm:text-5xl">
            Issuing Verifiable Digital Credentials at Enterprise Scale
          </h1>
          <p className="mt-4 text-lg text-slate-600">
            Multi-tenant certificate engine with vector PDF preservation, row-level security isolation, interactive Fabric.js designer, and automated bulk distribution.
          </p>

          {/* Quick Verification Search Box (Backward Compatible with v1) */}
          <div className="mt-8 bg-white p-3 rounded-2xl shadow-xl shadow-slate-200/60 border border-slate-200 max-w-xl mx-auto">
            <form onSubmit={handleVerify} className="flex items-center">
              <Search className="w-5 h-5 text-slate-400 ml-3 mr-2" />
              <input
                type="text"
                placeholder="Enter Certificate ID (e.g. CERT-1715421987654)..."
                value={certQuery}
                onChange={(e) => setCertQuery(e.target.value)}
                className="w-full bg-transparent border-none text-slate-800 placeholder-slate-400 text-sm focus:outline-none"
              />
              <button
                type="submit"
                className="bg-indigo-600 hover:bg-indigo-700 text-white text-sm font-semibold px-5 py-2.5 rounded-xl transition shadow-md shadow-indigo-200 shrink-0 ml-2"
              >
                Verify
              </button>
            </form>
          </div>
        </div>

        {/* Feature Cards Grid */}
        <div className="grid grid-cols-1 md:grid-cols-3 gap-8 mt-16">
          <div
            onClick={() => setCurrentView('designer')}
            className="bg-white p-6 rounded-2xl border border-slate-200 shadow-sm hover:shadow-md transition cursor-pointer hover:border-indigo-300"
          >
            <div className="w-10 h-10 bg-indigo-50 text-indigo-600 rounded-xl flex items-center justify-center mb-4">
              <LayoutTemplate className="w-5 h-5" />
            </div>
            <h3 className="text-lg font-bold text-slate-900 mb-2">Interactive Vector Designer</h3>
            <p className="text-sm text-slate-600">
              Fabric.js visual editor supporting single-page vector PDF background ingestion, normalized coordinate transformations, and dynamic placeholders.
            </p>
            <span className="inline-block mt-4 text-xs font-semibold text-indigo-600">Launch Designer &rarr;</span>
          </div>

          <div
            onClick={() => setShowIssuanceModal(true)}
            className="bg-white p-6 rounded-2xl border border-slate-200 shadow-sm hover:shadow-md transition cursor-pointer hover:border-indigo-300"
          >
            <div className="w-10 h-10 bg-emerald-50 text-emerald-600 rounded-xl flex items-center justify-center mb-4">
              <UploadCloud className="w-5 h-5" />
            </div>
            <h3 className="text-lg font-bold text-slate-900 mb-2">Bulk Issuance & Queue</h3>
            <p className="text-sm text-slate-600">
              Streamed CSV and XLSX ingestion (up to 50k rows), asynchronous SKIP LOCKED queue worker, configurable duplicate policies, and on-demand streamed ZIP.
            </p>
            <span className="inline-block mt-4 text-xs font-semibold text-emerald-600">Issue Certificates &rarr;</span>
          </div>

          <div
            onClick={() => setCurrentView('billing')}
            className="bg-white p-6 rounded-2xl border border-slate-200 shadow-sm hover:shadow-md transition cursor-pointer hover:border-indigo-300"
          >
            <div className="w-10 h-10 bg-blue-50 text-blue-600 rounded-xl flex items-center justify-center mb-4">
              <CreditCard className="w-5 h-5" />
            </div>
            <h3 className="text-lg font-bold text-slate-900 mb-2">Two-Stage Credit Wallet</h3>
            <p className="text-sm text-slate-600">
              Transaction-isolated credit reservation, Razorpay automated top-ups, and effectively-once background task recovery.
            </p>
            <span className="inline-block mt-4 text-xs font-semibold text-blue-600">Open Wallet & Billing &rarr;</span>
          </div>
        </div>
      </main>
      )}

      {/* Issuance Modal */}
      {showIssuanceModal && (
        <IssuanceDashboard onClose={() => setShowIssuanceModal(false)} />
      )}

      {/* Verification Modal */}
      {activeVerifyId && (
        <VerificationModal certId={activeVerifyId} onClose={() => setActiveVerifyId(null)} />
      )}

      {/* Footer */}
      <footer className="border-t border-slate-200 bg-white py-6">
        <div className="max-w-7xl mx-auto px-4 text-center text-xs text-slate-500">
          Digital Certificate Generator v2 &bull; Multi-Tenant B2B Digital Credential Platform &bull; Java 21 & React 18
        </div>
      </footer>
    </div>
  );
};

export default App;
