export interface LayoutElement {
  id: string;
  type: 'text' | 'qr_code' | 'image';
  key: string;
  label: string;
  x: number; // normalized 0.0 ... 1.0
  y: number; // normalized 0.0 ... 1.0
  width: number; // normalized 0.0 ... 1.0
  height: number; // normalized 0.0 ... 1.0
  fontSize?: number;
  fontFamily?: string;
  fontStyle?: 'NORMAL' | 'BOLD' | 'ITALIC' | 'BOLD_ITALIC';
  color?: string;
  alignment?: 'LEFT' | 'CENTER' | 'RIGHT';
  sampleValue?: string;
  defaultValue?: string;
  required?: boolean;
}

export interface LayoutDefinition {
  canvasWidth: number;
  canvasHeight: number;
  orientation: 'LANDSCAPE' | 'PORTRAIT';
  elements: LayoutElement[];
}

export interface TemplateVersion {
  id: string;
  organizationId: string;
  templateId: string;
  versionNumber: number;
  backgroundFileUrl: string;
  backgroundType: 'PDF' | 'PNG' | 'JPG';
  pageWidth: number;
  pageHeight: number;
  orientation: 'LANDSCAPE' | 'PORTRAIT';
  layout: LayoutDefinition;
  createdAt: string;
}

export interface Template {
  id: string;
  organizationId: string;
  name: string;
  currentVersionId: string;
  isArchived: boolean;
  createdAt: string;
  currentVersion?: TemplateVersion;
}

export interface UploadAssetResponse {
  fileUrl: string;
  fileType: 'PDF' | 'PNG' | 'JPG';
  mediaType: string;
  widthPt: number;
  heightPt: number;
  rotation: number;
  orientation: 'LANDSCAPE' | 'PORTRAIT';
  fileSizeBytes: number;
}

