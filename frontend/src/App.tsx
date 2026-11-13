import React, { useState } from 'react';
import { Award, ShieldCheck, CreditCard, LayoutTemplate, Search } from 'lucide-react';

export const App: React.FC = () => {
  const [certQuery, setCertQuery] = useState('');

  const handleVerify = (e: React.FormEvent) => {
    e.preventDefault();
    if (!certQuery.trim()) return;
    // Client-side quick search / API hook (preserving /verify?certId=...)
    window.location.href = `/verify?certId=${encodeURIComponent(certQuery.trim())}`;
  };

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 flex flex-col font-sans">
      {/* Top Navigation */}
      <header className="bg-white border-b border-slate-200 sticky top-0 z-50">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 h-16 flex items-center justify-between">
          <div className="flex items-center space-x-3">
            <div className="p-2 bg-indigo-600 rounded-lg text-white shadow-md shadow-indigo-200">
              <Award className="w-6 h-6" />
            </div>
            <div>
              <span className="font-bold text-xl tracking-tight text-slate-900">CertGen <span className="text-indigo-600">v2</span></span>
              <span className="ml-2 text-xs font-semibold px-2 py-0.5 bg-indigo-50 text-indigo-700 rounded-full border border-indigo-200">Enterprise SaaS</span>
            </div>
          </div>

          <nav className="flex items-center space-x-6">
            <a href="#verify" className="text-sm font-medium text-slate-600 hover:text-indigo-600 transition">Verify Certificate</a>
            <a href="#templates" className="text-sm font-medium text-slate-600 hover:text-indigo-600 transition">Templates</a>
            <a href="#wallet" className="text-sm font-medium text-slate-600 hover:text-indigo-600 transition">Wallet & Billing</a>
            <button className="text-sm font-medium text-white bg-indigo-600 hover:bg-indigo-700 px-4 py-2 rounded-lg transition shadow-sm">
              Sign In
            </button>
          </nav>
        </div>
      </header>

      {/* Hero & Public Verification Section */}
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
            Multi-tenant certificate engine with vector PDF preservation, row-level security isolation, and automated bulk distribution.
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
                className="w-full px-2 py-2 text-slate-800 placeholder-slate-400 focus:outline-none text-sm"
              />
              <button
                type="submit"
                className="bg-indigo-600 hover:bg-indigo-700 text-white font-medium px-5 py-2.5 rounded-xl text-sm transition shrink-0"
              >
                Verify
              </button>
            </form>
          </div>
        </div>

        {/* Feature Grid */}
        <div className="grid grid-cols-1 md:grid-cols-3 gap-8 mt-12">
          <div className="bg-white p-6 rounded-2xl border border-slate-200 shadow-sm hover:shadow-md transition">
            <div className="w-12 h-12 bg-indigo-50 text-indigo-600 rounded-xl flex items-center justify-center mb-4">
              <LayoutTemplate className="w-6 h-6" />
            </div>
            <h3 className="text-lg font-bold text-slate-900 mb-2">Vector PDF Engine</h3>
            <p className="text-sm text-slate-600">
              Preserves vector graphics and embedded fonts by appending PDF content streams using Apache PDFBox 3.x.
            </p>
          </div>

          <div className="bg-white p-6 rounded-2xl border border-slate-200 shadow-sm hover:shadow-md transition">
            <div className="w-12 h-12 bg-emerald-50 text-emerald-600 rounded-xl flex items-center justify-center mb-4">
              <ShieldCheck className="w-6 h-6" />
            </div>
            <h3 className="text-lg font-bold text-slate-900 mb-2">Cryptographic HMAC RLS</h3>
            <p className="text-sm text-slate-600">
              Tamper-proof PostgreSQL Row-Level Security verified through server-signed HMAC SHA-256 tokens.
            </p>
          </div>

          <div className="bg-white p-6 rounded-2xl border border-slate-200 shadow-sm hover:shadow-md transition">
            <div className="w-12 h-12 bg-amber-50 text-amber-600 rounded-xl flex items-center justify-center mb-4">
              <CreditCard className="w-6 h-6" />
            </div>
            <h3 className="text-lg font-bold text-slate-900 mb-2">Prepaid Credit Ledger</h3>
            <p className="text-sm text-slate-600">
              Two-stage credit reservation and settlement with strict event-specific idempotency and zero underflow.
            </p>
          </div>
        </div>
      </main>

      {/* Footer */}
      <footer className="bg-white border-t border-slate-200 py-6 mt-16 text-center text-xs text-slate-500">
        Digital Certificate Generator v2 &copy; {new Date().getFullYear()}. Preserving full v1 backward compatibility.
      </footer>
    </div>
  );
};

export default App;
