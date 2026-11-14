export interface WalletResponse {
  id: string;
  organizationId: string;
  availableBalance: number;
  reservedBalance: number;
  totalBalance: number;
  updatedAt: string;
}

export interface WalletTransaction {
  id: string;
  organizationId: string;
  walletId: string;
  idempotencyKey: string;
  amount: number;
  type: 'TOP_UP' | 'HOLD' | 'CHARGE' | 'REFUND' | 'BONUS';
  referenceType: string;
  referenceId: string;
  balanceAfter: number;
  createdAt: string;
}

export interface PricingConfig {
  id: string;
  organizationId: string | null;
  credentialType: string;
  creditCost: number;
  isActive: boolean;
  updatedAt: string;
}

export interface CreditPackage {
  id: string;
  name: string;
  credits: number;
  priceInr: number;
  isActive: boolean;
  createdAt: string;
}

export interface PaymentOrder {
  id: string;
  organizationId: string;
  creditPackageId: string;
  packageName: string;
  razorpayOrderId: string;
  razorpayPaymentId: string | null;
  amountInr: number;
  creditsAwarded: number;
  status: string;
  createdAt: string;
}

const getAuthHeaders = (): HeadersInit => {
  const token = localStorage.getItem('token') || '';
  return {
    'Content-Type': 'application/json',
    ...(token ? { Authorization: `Bearer ${token}` } : {})
  };
};

export const walletApi = {
  getWallet: async (): Promise<WalletResponse> => {
    const res = await fetch('/api/wallets/me', { headers: getAuthHeaders() });
    if (!res.ok) throw new Error('Failed to load wallet information');
    return res.json();
  },

  getTransactions: async (limit = 50, offset = 0): Promise<WalletTransaction[]> => {
    const res = await fetch(`/api/wallets/transactions?limit=${limit}&offset=${offset}`, {
      headers: getAuthHeaders()
    });
    if (!res.ok) throw new Error('Failed to load transaction history');
    return res.json();
  },

  getPricing: async (): Promise<PricingConfig[]> => {
    const res = await fetch('/api/pricing', { headers: getAuthHeaders() });
    if (!res.ok) throw new Error('Failed to load dynamic pricing rules');
    return res.json();
  },

  getCreditPackages: async (): Promise<CreditPackage[]> => {
    const res = await fetch('/api/credit-packages', { headers: getAuthHeaders() });
    if (!res.ok) throw new Error('Failed to load credit packages');
    return res.json();
  },

  getRazorpayKey: async (): Promise<string> => {
    const res = await fetch('/api/wallets/key', { headers: getAuthHeaders() });
    if (!res.ok) return '';
    const data = await res.json();
    return data.keyId || '';
  },

  createPaymentOrder: async (packageId: string): Promise<PaymentOrder> => {
    const res = await fetch('/api/wallets/orders', {
      method: 'POST',
      headers: getAuthHeaders(),
      body: JSON.stringify({ packageId })
    });
    if (!res.ok) {
      const err = await res.json().catch(() => ({}));
      throw new Error(err.error || 'Failed to create payment order');
    }
    return res.json();
  },

  verifyPayment: async (orderId: string, paymentId: string, signature: string): Promise<boolean> => {
    const res = await fetch('/api/wallets/orders/verify', {
      method: 'POST',
      headers: getAuthHeaders(),
      body: JSON.stringify({
        razorpayOrderId: orderId,
        razorpayPaymentId: paymentId,
        razorpaySignature: signature
      })
    });
    if (!res.ok) return false;
    const data = await res.json();
    return !!data.verified;
  },

  getPaymentOrders: async (limit = 50, offset = 0): Promise<PaymentOrder[]> => {
    const res = await fetch(`/api/wallets/orders?limit=${limit}&offset=${offset}`, {
      headers: getAuthHeaders()
    });
    if (!res.ok) throw new Error('Failed to load payment orders');
    return res.json();
  }
};
