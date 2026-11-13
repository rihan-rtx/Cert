import { LayoutDefinition, Template, TemplateVersion, UploadAssetResponse } from '../types/template';

const API_BASE = '/api';

export const templateApi = {
  async listTemplates(): Promise<Template[]> {
    const res = await fetch(`${API_BASE}/templates`, {
      headers: {
        Authorization: `Bearer ${localStorage.getItem('token') || ''}`,
      },
    });
    if (!res.ok) throw new Error('Failed to load templates');
    return res.json();
  },

  async createTemplate(
    name: string,
    layout: LayoutDefinition,
    backgroundFileUrl: string,
    backgroundType: 'PDF' | 'PNG' | 'JPG'
  ): Promise<Template> {
    const res = await fetch(`${API_BASE}/templates`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${localStorage.getItem('token') || ''}`,
      },
      body: JSON.stringify({
        name,
        backgroundFileUrl,
        backgroundType,
        pageWidth: layout.canvasWidth,
        pageHeight: layout.canvasHeight,
        orientation: layout.orientation,
        layout,
      }),
    });
    if (!res.ok) {
      const err = await res.json().catch(() => ({}));
      throw new Error(err.error || 'Failed to create template');
    }
    return res.json();
  },

  async createTemplateVersion(
    templateId: string,
    layout: LayoutDefinition,
    backgroundFileUrl: string,
    backgroundType: 'PDF' | 'PNG' | 'JPG'
  ): Promise<TemplateVersion> {
    const res = await fetch(`${API_BASE}/templates/${templateId}/versions`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${localStorage.getItem('token') || ''}`,
      },
      body: JSON.stringify({
        backgroundFileUrl,
        backgroundType,
        pageWidth: layout.canvasWidth,
        pageHeight: layout.canvasHeight,
        orientation: layout.orientation,
        layout,
      }),
    });
    if (!res.ok) {
      const err = await res.json().catch(() => ({}));
      throw new Error(err.error || 'Failed to create template version');
    }
    return res.json();
  },

  async previewTemplate(
    layout: LayoutDefinition,
    backgroundFileUrl: string,
    backgroundType: 'PDF' | 'PNG' | 'JPG',
    sampleData?: Record<string, string>
  ): Promise<string> {
    const res = await fetch(`${API_BASE}/templates/preview`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${localStorage.getItem('token') || ''}`,
      },
      body: JSON.stringify({
        backgroundFileUrl,
        backgroundType,
        layout,
        sampleData: sampleData || {
          recipient_name: 'Jane Alexandra Doe',
          course_name: 'Advanced Distributed Systems',
          certificate_id: 'CERT-DEMO-2026',
          issue_date: '2026-11-13',
          verification_url: 'https://certgen.io/verify?certId=CERT-DEMO-2026',
        },
      }),
    });

    if (!res.ok) {
      const err = await res.json().catch(() => ({}));
      throw new Error(err.error || 'Failed to generate preview PDF');
    }

    const blob = await res.blob();
    return URL.createObjectURL(blob);
  },

  async uploadAsset(file: File): Promise<UploadAssetResponse> {
    const formData = new FormData();
    formData.append('file', file);

    const res = await fetch(`${API_BASE}/templates/upload-asset`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${localStorage.getItem('token') || ''}`,
      },
      body: formData,
    });

    if (!res.ok) {
      const err = await res.json().catch(() => ({}));
      throw new Error(err.error || 'Failed to upload asset');
    }
    return res.json();
  },
};

