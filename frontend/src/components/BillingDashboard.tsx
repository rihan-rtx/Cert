import React, { useState, useEffect } from 'react';
import {
  Wallet,
  CreditCard,
  ArrowUpRight,
  ArrowDownLeft,
  CheckCircle2,
  AlertCircle,
  Zap,
  Sparkles,
  RefreshCw,
  ShoppingBag
} from 'lucide-react';
import {
  walletApi,
  WalletResponse,
  WalletTransaction,
  PricingConfig,
  CreditPackage,
  PaymentOrder
} from '../api/walletApi';

export const BillingDashboard: React.FC = () => {
  const [wallet, setWallet] = useState<WalletResponse | null>(null);
  const [transactions, setTransactions] = useState<WalletTransaction[]>([]);
  const [pricing, setPricing] = useState<PricingConfig[]>([]);
  const [packages, setPackages] = useState<CreditPackage[]>([]);
  const [orders, setOrders] = useState<PaymentOrder[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [activeTab, setActiveTab] = useState<'ledger' | 'orders'>('ledger');
  const [purchasingPackageId, setPurchasingPackageId] = useState<string | null>(null);
  const [purchaseSuccessMessage, setPurchaseSuccessMessage] = useState<string | null>(null);

  const loadBillingData = async () => {
    try {
      setLoading(true);
      setError(null);
      const [walletRes, txRes, pricingRes, pkgsRes, ordersRes] = await Promise.all([
        walletApi.getWallet().catch(() => null),
        walletApi.getTransactions(50, 0).catch(() => []),
        walletApi.getPricing().catch(() => []),
        walletApi.getCreditPackages().catch(() => []),
        walletApi.getPaymentOrders(50, 0).catch(() => [])
      ]);

      if (walletRes) setWallet(walletRes);
      setTransactions(txRes);
      setPricing(pricingRes);
      setPackages(pkgsRes);
      setOrders(ordersRes);
    } catch (err: any) {
      setError(err.message || 'Failed to load billing information');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadBillingData();
  }, []);

  const handleInitiatePurchase = async (pkg: CreditPackage) => {
    try {
      setPurchasingPackageId(pkg.id);
      setError(null);
      setPurchaseSuccessMessage(null);

      const order = await walletApi.createPaymentOrder(pkg.id);
      const keyId = await walletApi.getRazorpayKey();

      // Check if real Razorpay Checkout is available in window
      if (typeof (window as any).Razorpay !== 'undefined' && keyId && !keyId.startsWith('rzp_test_placeholder')) {
        const options = {
          key: keyId,
          amount: Math.round(pkg.priceInr * 100),
          currency: 'INR',
          name: 'CertGen Enterprise',
          description: `Credit Package: ${pkg.name}`,
          order_id: order.razorpayOrderId,
          handler: async (response: any) => {
            const verified = await walletApi.verifyPayment(
              response.razorpay_order_id,
              response.razorpay_payment_id,
              response.razorpay_signature
            );
            if (verified) {
              setPurchaseSuccessMessage(`Payment successful! Verification confirmed for Order: ${response.razorpay_order_id}`);
              loadBillingData();
            } else {
              setError('Payment signature verification failed. Please contact support.');
            }
          },
          prefill: {
            name: 'Workspace Admin',
            email: 'admin@certgen.io'
          },
          theme: {
            color: '#4f46e5'
          }
        };

        const rzp = new (window as any).Razorpay(options);
        rzp.open();
      } else {
        // Development / Test Environment Simulator
        setPurchaseSuccessMessage(
          `Test Payment Order created (${order.razorpayOrderId}). In test mode, credit allocation occurs via the webhook gateway simulation.`
        );
        loadBillingData();
      }
    } catch (err: any) {
      setError(err.message || 'Failed to initialize payment');
    } finally {
      setPurchasingPackageId(null);
    }
  };

  if (loading) {
    return (
      <div className="flex flex-col items-center justify-center p-12 space-y-4">
        <RefreshCw className="w-8 h-8 text-indigo-600 animate-spin" />
        <p className="text-slate-600 font-medium">Loading credit wallet and billing data...</p>
      </div>
    );
  }

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-8">
      {/* Header */}
      <div className="flex flex-col md:flex-row md:items-center md:justify-between gap-4 pb-6 border-b border-slate-200">
        <div>
          <h1 className="text-2xl font-bold text-slate-900 tracking-tight flex items-center gap-2">
            <Wallet className="w-7 h-7 text-indigo-600" />
            Credit Wallet & Billing
          </h1>
          <p className="text-sm text-slate-500 mt-1">
            Manage your organization's credits, purchase package top-ups, and review your immutable transaction ledger.
          </p>
        </div>
        <button
          onClick={loadBillingData}
          className="inline-flex items-center gap-2 px-3 py-1.5 text-xs font-semibold text-slate-700 bg-white border border-slate-300 rounded-lg shadow-sm hover:bg-slate-50 transition"
        >
          <RefreshCw className="w-3.5 h-3.5" />
          Refresh Balance
        </button>
      </div>

      {/* Notifications */}
      {error && (
        <div className="p-4 bg-red-50 border border-red-200 rounded-xl flex items-start gap-3 text-red-800 text-sm">
          <AlertCircle className="w-5 h-5 flex-shrink-0 text-red-600 mt-0.5" />
          <span>{error}</span>
        </div>
      )}

      {purchaseSuccessMessage && (
        <div className="p-4 bg-emerald-50 border border-emerald-200 rounded-xl flex items-start gap-3 text-emerald-800 text-sm">
          <CheckCircle2 className="w-5 h-5 flex-shrink-0 text-emerald-600 mt-0.5" />
          <span>{purchaseSuccessMessage}</span>
        </div>
      )}

      {/* Top Cards: Balance & Dynamic Pricing */}
      <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
        {/* Available Balance */}
        <div className="bg-gradient-to-br from-indigo-900 to-indigo-800 text-white rounded-2xl p-6 shadow-xl relative overflow-hidden">
          <div className="absolute right-0 top-0 translate-x-4 -translate-y-4 opacity-10">
            <Wallet className="w-48 h-48" />
          </div>
          <div className="flex items-center justify-between mb-4">
            <span className="text-xs font-semibold tracking-wider uppercase text-indigo-200">Available Credits</span>
            <span className="p-1.5 bg-indigo-700/60 rounded-lg text-indigo-300">
              <Zap className="w-4 h-4" />
            </span>
          </div>
          <div className="text-3xl font-extrabold tracking-tight">
            {wallet ? Number(wallet.availableBalance).toLocaleString() : '0.00'}
          </div>
          <div className="mt-4 flex items-center justify-between text-xs text-indigo-200 border-t border-indigo-700/60 pt-3">
            <span>Reserved in queue:</span>
            <span className="font-semibold text-white">
              {wallet ? Number(wallet.reservedBalance).toLocaleString() : '0.00'} credits
            </span>
          </div>
        </div>

        {/* Total Balance Card */}
        <div className="bg-white rounded-2xl p-6 shadow-sm border border-slate-200 flex flex-col justify-between">
          <div>
            <div className="flex items-center justify-between mb-4">
              <span className="text-xs font-semibold tracking-wider uppercase text-slate-500">Total Credit Balance</span>
              <span className="p-1.5 bg-emerald-50 rounded-lg text-emerald-600">
                <CheckCircle2 className="w-4 h-4" />
              </span>
            </div>
            <div className="text-3xl font-bold text-slate-900">
              {wallet ? Number(wallet.totalBalance).toLocaleString() : '0.00'}
            </div>
            <p className="text-xs text-slate-500 mt-2">
              All balance transactions are atomic, two-stage verified, and protected by PostgreSQL row-level locks.
            </p>
          </div>
          <div className="text-xs text-slate-400 mt-4">
            Last updated: {wallet ? new Date(wallet.updatedAt).toLocaleTimeString() : 'N/A'}
          </div>
        </div>

        {/* Dynamic Pricing Rates */}
        <div className="bg-white rounded-2xl p-6 shadow-sm border border-slate-200 flex flex-col justify-between">
          <div>
            <div className="flex items-center justify-between mb-3">
              <span className="text-xs font-semibold tracking-wider uppercase text-slate-500">Applicable Pricing</span>
              <span className="p-1.5 bg-indigo-50 rounded-lg text-indigo-600">
                <Sparkles className="w-4 h-4" />
              </span>
            </div>
            <div className="space-y-2 mt-2">
              {pricing.map((p) => (
                <div key={p.id} className="flex items-center justify-between text-xs py-1 border-b border-slate-100 last:border-none">
                  <span className="font-medium text-slate-700">{p.credentialType}</span>
                  <span className="font-semibold px-2 py-0.5 bg-slate-100 text-slate-800 rounded">
                    {Number(p.creditCost).toFixed(2)} credits/cert
                  </span>
                </div>
              ))}
              {pricing.length === 0 && (
                <div className="text-xs text-slate-400">Default: 1.00 credit per certificate</div>
              )}
            </div>
          </div>
          <div className="text-xs text-slate-500 mt-4 bg-slate-50 p-2.5 rounded-lg border border-slate-100">
            Credits are reserved before issuance and charged only upon successful generation.
          </div>
        </div>
      </div>

      {/* Credit Packages Section */}
      <div>
        <div className="mb-4">
          <h2 className="text-lg font-bold text-slate-900 flex items-center gap-2">
            <ShoppingBag className="w-5 h-5 text-indigo-600" />
            Top Up Credits
          </h2>
          <p className="text-xs text-slate-500">
            Select a verified credit package to top up via Razorpay secure checkout.
          </p>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
          {packages.map((pkg) => (
            <div
              key={pkg.id}
              className="bg-white rounded-2xl p-6 border border-slate-200 shadow-sm hover:border-indigo-300 hover:shadow-md transition flex flex-col justify-between"
            >
              <div>
                <div className="flex items-center justify-between">
                  <h3 className="font-bold text-slate-900 text-base">{pkg.name}</h3>
                  <span className="text-xs font-semibold px-2.5 py-0.5 bg-indigo-50 text-indigo-700 rounded-full border border-indigo-200">
                    Instant Top-up
                  </span>
                </div>
                <div className="mt-4 flex items-baseline gap-1">
                  <span className="text-3xl font-extrabold text-slate-900">
                    ₹{Number(pkg.priceInr).toLocaleString()}
                  </span>
                  <span className="text-xs text-slate-500">INR</span>
                </div>
                <div className="mt-2 text-sm font-semibold text-emerald-600 flex items-center gap-1.5">
                  <Zap className="w-4 h-4" />
                  <span>{Number(pkg.credits).toLocaleString()} Credits</span>
                </div>
                <p className="mt-3 text-xs text-slate-500">
                  Approx. ₹{(Number(pkg.priceInr) / Number(pkg.credits)).toFixed(2)} per credit. Valid for all templates and bulk generation.
                </p>
              </div>

              <button
                disabled={purchasingPackageId === pkg.id}
                onClick={() => handleInitiatePurchase(pkg)}
                className="mt-6 w-full py-2.5 px-4 bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold rounded-xl shadow-md shadow-indigo-100 disabled:opacity-50 transition flex items-center justify-center gap-2"
              >
                {purchasingPackageId === pkg.id ? (
                  <>
                    <RefreshCw className="w-4 h-4 animate-spin" />
                    <span>Processing...</span>
                  </>
                ) : (
                  <>
                    <CreditCard className="w-4 h-4" />
                    <span>Purchase with Razorpay</span>
                  </>
                )}
              </button>
            </div>
          ))}
        </div>
      </div>

      {/* Tabs & Ledger Tables */}
      <div className="bg-white rounded-2xl border border-slate-200 shadow-sm overflow-hidden">
        <div className="border-b border-slate-200 px-6 py-3 flex items-center justify-between">
          <div className="flex space-x-4">
            <button
              onClick={() => setActiveTab('ledger')}
              className={`text-xs font-semibold py-2 px-3 rounded-lg transition ${
                activeTab === 'ledger'
                  ? 'bg-indigo-50 text-indigo-700'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Transaction Ledger ({transactions.length})
            </button>
            <button
              onClick={() => setActiveTab('orders')}
              className={`text-xs font-semibold py-2 px-3 rounded-lg transition ${
                activeTab === 'orders'
                  ? 'bg-indigo-50 text-indigo-700'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              Payment Orders ({orders.length})
            </button>
          </div>
        </div>

        {activeTab === 'ledger' ? (
          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse text-xs">
              <thead>
                <tr className="bg-slate-50 text-slate-500 font-semibold border-b border-slate-200">
                  <th className="py-3 px-4">Type</th>
                  <th className="py-3 px-4">Amount</th>
                  <th className="py-3 px-4">Reference</th>
                  <th className="py-3 px-4">Balance After</th>
                  <th className="py-3 px-4">Idempotency Key</th>
                  <th className="py-3 px-4">Timestamp</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {transactions.map((tx) => {
                  const isCredit = Number(tx.amount) > 0;
                  return (
                    <tr key={tx.id} className="hover:bg-slate-50/60 transition">
                      <td className="py-3 px-4">
                        <span
                          className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-full font-semibold text-[11px] ${
                            tx.type === 'TOP_UP'
                              ? 'bg-emerald-50 text-emerald-700'
                              : tx.type === 'CHARGE'
                              ? 'bg-rose-50 text-rose-700'
                              : tx.type === 'HOLD'
                              ? 'bg-amber-50 text-amber-700'
                              : 'bg-indigo-50 text-indigo-700'
                          }`}
                        >
                          {isCredit ? <ArrowDownLeft className="w-3 h-3" /> : <ArrowUpRight className="w-3 h-3" />}
                          {tx.type}
                        </span>
                      </td>
                      <td
                        className={`py-3 px-4 font-bold ${
                          isCredit ? 'text-emerald-600' : 'text-slate-900'
                        }`}
                      >
                        {isCredit ? `+${Number(tx.amount).toFixed(2)}` : Number(tx.amount).toFixed(2)}
                      </td>
                      <td className="py-3 px-4 text-slate-600 font-mono text-[11px]">
                        {tx.referenceType}: {tx.referenceId}
                      </td>
                      <td className="py-3 px-4 font-semibold text-slate-900">
                        {Number(tx.balanceAfter).toFixed(2)}
                      </td>
                      <td className="py-3 px-4 font-mono text-[10px] text-slate-400 truncate max-w-xs">
                        {tx.idempotencyKey}
                      </td>
                      <td className="py-3 px-4 text-slate-500 whitespace-nowrap">
                        {new Date(tx.createdAt).toLocaleString()}
                      </td>
                    </tr>
                  );
                })}
                {transactions.length === 0 && (
                  <tr>
                    <td colSpan={6} className="py-8 text-center text-slate-400">
                      No wallet transactions recorded yet.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse text-xs">
              <thead>
                <tr className="bg-slate-50 text-slate-500 font-semibold border-b border-slate-200">
                  <th className="py-3 px-4">Razorpay Order ID</th>
                  <th className="py-3 px-4">Package</th>
                  <th className="py-3 px-4">Amount</th>
                  <th className="py-3 px-4">Credits</th>
                  <th className="py-3 px-4">Payment ID</th>
                  <th className="py-3 px-4">Status</th>
                  <th className="py-3 px-4">Date</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {orders.map((ord) => (
                  <tr key={ord.id} className="hover:bg-slate-50/60 transition">
                    <td className="py-3 px-4 font-mono font-medium text-slate-800">
                      {ord.razorpayOrderId}
                    </td>
                    <td className="py-3 px-4 text-slate-700 font-medium">{ord.packageName}</td>
                    <td className="py-3 px-4 font-bold text-slate-900">
                      ₹{Number(ord.amountInr).toLocaleString()}
                    </td>
                    <td className="py-3 px-4 text-emerald-600 font-semibold">
                      +{Number(ord.creditsAwarded).toLocaleString()}
                    </td>
                    <td className="py-3 px-4 font-mono text-[11px] text-slate-500">
                      {ord.razorpayPaymentId || '—'}
                    </td>
                    <td className="py-3 px-4">
                      <span
                        className={`inline-flex items-center px-2 py-0.5 rounded-full font-semibold text-[11px] ${
                          ord.status === 'SUCCESS'
                            ? 'bg-emerald-50 text-emerald-700'
                            : ord.status === 'FAILED'
                            ? 'bg-rose-50 text-rose-700'
                            : 'bg-amber-50 text-amber-700'
                        }`}
                      >
                        {ord.status}
                      </span>
                    </td>
                    <td className="py-3 px-4 text-slate-500 whitespace-nowrap">
                      {new Date(ord.createdAt).toLocaleString()}
                    </td>
                  </tr>
                ))}
                {orders.length === 0 && (
                  <tr>
                    <td colSpan={7} className="py-8 text-center text-slate-400">
                      No purchase orders initiated yet.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
};
