import React, { useEffect, useRef, useState } from 'react';
import { fabric } from 'fabric';
import {
  Type,
  QrCode,
  Save,
  Eye,
  Trash2,
  Bold,
  Italic,
  AlignLeft,
  AlignCenter,
  AlignRight,
  Upload,
  Layers,
  Sparkles,
  AlertCircle
} from 'lucide-react';
import { LayoutDefinition, LayoutElement, Template, UploadAssetResponse } from '../types/template';

interface TemplateDesignerProps {
  initialTemplate?: Template | null;
  onSave?: (templateName: string, layout: LayoutDefinition, bgFileUrl: string, bgType: 'PDF' | 'PNG' | 'JPG') => Promise<void>;
  onPreview?: (layout: LayoutDefinition, bgFileUrl: string, bgType: 'PDF' | 'PNG' | 'JPG') => Promise<string | null>;
}

export const TemplateDesigner: React.FC<TemplateDesignerProps> = ({
  initialTemplate,
  onSave,
  onPreview
}) => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const [fabricCanvas, setFabricCanvas] = useState<fabric.Canvas | null>(null);

  // Template State
  const [templateName, setTemplateName] = useState(initialTemplate?.name || 'New Certificate Template');
  const [backgroundUrl, setBackgroundUrl] = useState<string>(
    initialTemplate?.currentVersion?.backgroundFileUrl || '/uploads/templates/sample-bg.pdf'
  );
  const [backgroundType, setBackgroundType] = useState<'PDF' | 'PNG' | 'JPG'>(
    initialTemplate?.currentVersion?.backgroundType || 'PDF'
  );
  const [pageWidth, setPageWidth] = useState<number>(initialTemplate?.currentVersion?.pageWidth || 842);
  const [pageHeight, setPageHeight] = useState<number>(initialTemplate?.currentVersion?.pageHeight || 595);
  const [selectedElementId, setSelectedElementId] = useState<string | null>(null);
  const [elements, setElements] = useState<LayoutElement[]>(
    initialTemplate?.currentVersion?.layout.elements || []
  );

  // Inspector State
  const [activeElemProps, setActiveElemProps] = useState<Partial<LayoutElement>>({});
  const [isSaving, setIsSaving] = useState(false);
  const [previewPdfBlobUrl, setPreviewPdfBlobUrl] = useState<string | null>(null);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [warningMessage, setWarningMessage] = useState<string | null>(null);

  // 1. Initialize Fabric Canvas
  useEffect(() => {
    if (!canvasRef.current || !containerRef.current) return;

    const canvas = new fabric.Canvas(canvasRef.current, {
      width: pageWidth,
      height: pageHeight,
      backgroundColor: '#f8fafc',
      selection: true,
      preserveObjectStacking: true,
    });

    // Snap & alignment guides on moving
    canvas.on('object:moving', (e) => {
      const obj = e.target;
      if (!obj) return;

      const snapTolerance = 10;
      const centerX = canvas.getWidth() / 2;
      const centerY = canvas.getHeight() / 2;

      // Snap to horizontal center
      if (Math.abs((obj.left || 0) + (obj.getScaledWidth() / 2) - centerX) < snapTolerance) {
        obj.set({ left: centerX - (obj.getScaledWidth() / 2) });
      }

      // Snap to vertical center
      if (Math.abs((obj.top || 0) + (obj.getScaledHeight() / 2) - centerY) < snapTolerance) {
        obj.set({ top: centerY - (obj.getScaledHeight() / 2) });
      }

      // Keep within canvas bounds
      if ((obj.left || 0) < 0) obj.set({ left: 0 });
      if ((obj.top || 0) < 0) obj.set({ top: 0 });
      if ((obj.left || 0) + obj.getScaledWidth() > canvas.getWidth()) {
        obj.set({ left: canvas.getWidth() - obj.getScaledWidth() });
      }
      if ((obj.top || 0) + obj.getScaledHeight() > canvas.getHeight()) {
        obj.set({ top: canvas.getHeight() - obj.getScaledHeight() });
      }
    });

    // Selection listener
    canvas.on('selection:created', (e) => handleObjectSelected(e.selected?.[0]));
    canvas.on('selection:updated', (e) => handleObjectSelected(e.selected?.[0]));
    canvas.on('selection:cleared', () => {
      setSelectedElementId(null);
      setActiveElemProps({});
    });

    setFabricCanvas(canvas);

    return () => {
      canvas.dispose();
    };
  }, [pageWidth, pageHeight]);

  // Load existing elements when canvas is ready
  useEffect(() => {
    if (!fabricCanvas) return;

    fabricCanvas.clear();
    fabricCanvas.setBackgroundColor('#ffffff', fabricCanvas.renderAll.bind(fabricCanvas));

    // If initial elements exist, render them
    if (elements.length > 0) {
      elements.forEach((elem) => addFabricObject(elem, fabricCanvas));
    } else {
      // Default certificate template starter elements
      const defaultName: LayoutElement = {
        id: 'recipient_name',
        type: 'text',
        key: 'recipient_name',
        label: 'Recipient Full Name',
        sampleValue: 'Jane Alexandra Doe',
        x: 0.20,
        y: 0.40,
        width: 0.60,
        height: 0.08,
        fontSize: 32,
        fontFamily: 'HELVETICA',
        fontStyle: 'BOLD',
        color: '#1e293b',
        alignment: 'CENTER',
        required: true
      };

      const defaultCourse: LayoutElement = {
        id: 'course_name',
        type: 'text',
        key: 'course_name',
        label: 'Course / Credential Title',
        sampleValue: 'Advanced Distributed Systems & Microservices',
        x: 0.20,
        y: 0.52,
        width: 0.60,
        height: 0.06,
        fontSize: 20,
        fontFamily: 'HELVETICA',
        fontStyle: 'NORMAL',
        color: '#475569',
        alignment: 'CENTER',
        required: true
      };

      const defaultQr: LayoutElement = {
        id: 'qr_code',
        type: 'qr_code',
        key: 'qr_code',
        label: 'Verification QR Code',
        x: 0.82,
        y: 0.78,
        width: 0.12,
        height: 0.12,
        required: true
      };

      setElements([defaultName, defaultCourse, defaultQr]);
      addFabricObject(defaultName, fabricCanvas);
      addFabricObject(defaultCourse, fabricCanvas);
      addFabricObject(defaultQr, fabricCanvas);
    }
  }, [fabricCanvas]);

  const handleObjectSelected = (obj?: fabric.Object) => {
    if (!obj || !(obj as any).elementId) {
      setSelectedElementId(null);
      setActiveElemProps({});
      return;
    }

    const id = (obj as any).elementId;
    setSelectedElementId(id);

    setElements((prev) => {
      const found = prev.find((e) => e.id === id);
      if (found) {
        setActiveElemProps({ ...found });
      }
      return prev;
    });
  };

  const addFabricObject = (elem: LayoutElement, canvas: fabric.Canvas) => {
    const canvasW = canvas.getWidth();
    const canvasH = canvas.getHeight();

    const left = elem.x * canvasW;
    const top = elem.y * canvasH;
    const width = elem.width * canvasW;

    if (elem.type === 'qr_code') {
      const qrSize = Math.max(60, elem.width * canvasW);
      const rect = new fabric.Rect({
        width: qrSize,
        height: qrSize,
        fill: '#f1f5f9',
        stroke: '#0284c7',
        strokeWidth: 2,
        strokeDashArray: [4, 4],
        rx: 4,
        ry: 4,
      });

      const text = new fabric.Text('QR CODE', {
        fontSize: 12,
        fontFamily: 'sans-serif',
        fill: '#0284c7',
        originX: 'center',
        originY: 'center',
        left: qrSize / 2,
        top: qrSize / 2,
      });

      const group = new fabric.Group([rect, text], {
        left,
        top,
        selectable: true,
        hasControls: true,
      });
      (group as any).elementId = elem.id;
      canvas.add(group);
    } else {
      const displayText = elem.sampleValue || elem.defaultValue || elem.label || `{{${elem.key}}}`;
      const textObj = new fabric.Text(displayText, {
        left,
        top,
        width,
        fontSize: elem.fontSize || 24,
        fontFamily: elem.fontFamily || 'Helvetica',
        fontWeight: elem.fontStyle?.includes('BOLD') ? 'bold' : 'normal',
        fontStyle: elem.fontStyle?.includes('ITALIC') ? 'italic' : 'normal',
        fill: elem.color || '#000000',
        textAlign: elem.alignment?.toLowerCase() || 'left',
        originX: 'left',
        originY: 'top',
      });
      (textObj as any).elementId = elem.id;
      canvas.add(textObj);
    }

    canvas.renderAll();
  };

  const addPlaceholder = (type: 'text' | 'qr_code' | 'image', key: string, label: string) => {
    if (!fabricCanvas) return;

    const id = `${key}_${Date.now()}`;
    const newElem: LayoutElement = {
      id,
      type,
      key,
      label,
      sampleValue: type === 'text' ? `Sample ${label}` : undefined,
      x: 0.3,
      y: 0.3,
      width: type === 'qr_code' ? 0.12 : 0.4,
      height: type === 'qr_code' ? 0.12 : 0.06,
      fontSize: 20,
      fontFamily: 'HELVETICA',
      fontStyle: 'NORMAL',
      color: '#0f172a',
      alignment: 'CENTER'
    };

    setElements((prev) => [...prev, newElem]);
    addFabricObject(newElem, fabricCanvas);

    // Select the newly added element
    const objects = fabricCanvas.getObjects();
    const addedObj = objects.find((o) => (o as any).elementId === id);
    if (addedObj) {
      fabricCanvas.setActiveObject(addedObj);
      fabricCanvas.renderAll();
      handleObjectSelected(addedObj);
    }
  };

  const updateSelectedProperty = (field: keyof LayoutElement, value: any) => {
    if (!selectedElementId || !fabricCanvas) return;

    setActiveElemProps((prev) => ({ ...prev, [field]: value }));

    setElements((prev) =>
      prev.map((e) => {
        if (e.id === selectedElementId) {
          return { ...e, [field]: value };
        }
        return e;
      })
    );

    const activeObj = fabricCanvas.getActiveObject();
    if (!activeObj) return;

    if (field === 'fontSize') {
      (activeObj as any).set('fontSize', Number(value));
    } else if (field === 'fontFamily') {
      (activeObj as any).set('fontFamily', value);
    } else if (field === 'color') {
      (activeObj as any).set('fill', value);
    } else if (field === 'alignment') {
      (activeObj as any).set('textAlign', (value as string).toLowerCase());
    } else if (field === 'sampleValue' && (activeObj as any).type === 'text') {
      (activeObj as any).set('text', value || `{{${activeElemProps.key}}}`);
    } else if (field === 'fontStyle') {
      (activeObj as any).set('fontWeight', value?.includes('BOLD') ? 'bold' : 'normal');
      (activeObj as any).set('fontStyle', value?.includes('ITALIC') ? 'italic' : 'normal');
    }

    fabricCanvas.renderAll();
  };

  const deleteSelectedElement = () => {
    if (!selectedElementId || !fabricCanvas) return;
    const activeObj = fabricCanvas.getActiveObject();
    if (activeObj) {
      fabricCanvas.remove(activeObj);
      fabricCanvas.discardActiveObject();
      fabricCanvas.renderAll();
    }
    setElements((prev) => prev.filter((e) => e.id !== selectedElementId));
    setSelectedElementId(null);
    setActiveElemProps({});
  };

  // Synchronize Fabric coordinates back to normalized percentage coordinates [0.0, 1.0]
  const extractNormalizedLayout = (): LayoutDefinition => {
    if (!fabricCanvas) {
      return {
        canvasWidth: pageWidth,
        canvasHeight: pageHeight,
        orientation: pageWidth >= pageHeight ? 'LANDSCAPE' : 'PORTRAIT',
        elements: elements
      };
    }

    const canvasW = fabricCanvas.getWidth();
    const canvasH = fabricCanvas.getHeight();

    const normalizedElements: LayoutElement[] = elements.map((elem) => {
      const obj = fabricCanvas.getObjects().find((o) => (o as any).elementId === elem.id);
      if (obj) {
        const left = obj.left || 0;
        const top = obj.top || 0;
        const width = obj.getScaledWidth();
        const height = obj.getScaledHeight();

        return {
          ...elem,
          x: Math.max(0, Math.min(1.0, Number((left / canvasW).toFixed(4)))),
          y: Math.max(0, Math.min(1.0, Number((top / canvasH).toFixed(4)))),
          width: Math.max(0.01, Math.min(1.0, Number((width / canvasW).toFixed(4)))),
          height: Math.max(0.01, Math.min(1.0, Number((height / canvasH).toFixed(4)))),
        };
      }
      return elem;
    });

    return {
      canvasWidth: pageWidth,
      canvasHeight: pageHeight,
      orientation: pageWidth >= pageHeight ? 'LANDSCAPE' : 'PORTRAIT',
      elements: normalizedElements
    };
  };

  const handleSave = async () => {
    setErrorMessage(null);
    setWarningMessage(null);
    setIsSaving(true);
    try {
      const layout = extractNormalizedLayout();
      if (onSave) {
        await onSave(templateName, layout, backgroundUrl, backgroundType);
      }
    } catch (err: any) {
      setErrorMessage(err.message || 'Failed to save template');
    } finally {
      setIsSaving(false);
    }
  };

  const handlePreview = async () => {
    setErrorMessage(null);
    try {
      const layout = extractNormalizedLayout();
      if (onPreview) {
        const url = await onPreview(layout, backgroundUrl, backgroundType);
        if (url) {
          setPreviewPdfBlobUrl(url);
        }
      }
    } catch (err: any) {
      setErrorMessage(err.message || 'Failed to generate PDF preview');
    }
  };

  const handleFileUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;

    const formData = new FormData();
    formData.append('file', file);

    try {
      const res = await fetch('/api/templates/upload-asset', {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${localStorage.getItem('token') || ''}`,
        },
        body: formData,
      });

      if (!res.ok) {
        throw new Error(`Upload failed: ${res.statusText}`);
      }

      const data: UploadAssetResponse = await res.json();
      setBackgroundUrl(data.fileUrl);
      setBackgroundType(data.fileType);
      if (data.widthPt > 0 && data.heightPt > 0) {
        setPageWidth(Math.round(data.widthPt));
        setPageHeight(Math.round(data.heightPt));
      }
    } catch (err: any) {
      setErrorMessage(err.message || 'Failed to upload background asset');
    }
  };

  return (
    <div className="flex flex-col h-screen bg-slate-100 overflow-hidden font-sans">
      {/* Top Navbar */}
      <header className="h-16 bg-white border-b border-slate-200 px-6 flex items-center justify-between z-10">
        <div className="flex items-center space-x-4">
          <input
            type="text"
            value={templateName}
            onChange={(e) => setTemplateName(e.target.value)}
            className="text-lg font-bold text-slate-800 border-b border-transparent hover:border-slate-300 focus:border-indigo-600 focus:outline-none px-1 py-0.5 rounded transition"
          />
          <span className="text-xs px-2.5 py-1 bg-indigo-50 text-indigo-700 font-semibold rounded-full border border-indigo-200">
            {backgroundType} Background ({pageWidth}x{pageHeight} pt)
          </span>
        </div>

        <div className="flex items-center space-x-3">
          <button
            onClick={handlePreview}
            className="inline-flex items-center space-x-2 px-3.5 py-2 text-sm font-medium text-slate-700 bg-white border border-slate-300 hover:bg-slate-50 rounded-lg shadow-sm transition"
          >
            <Eye className="w-4 h-4 text-slate-600" />
            <span>Preview PDF</span>
          </button>

          <button
            onClick={handleSave}
            disabled={isSaving}
            className="inline-flex items-center space-x-2 px-4 py-2 text-sm font-medium text-white bg-indigo-600 hover:bg-indigo-700 disabled:opacity-50 rounded-lg shadow-sm transition"
          >
            <Save className="w-4 h-4" />
            <span>{isSaving ? 'Saving...' : 'Save Template Version'}</span>
          </button>
        </div>
      </header>

      {/* Main Workspace Area */}
      <div className="flex-1 flex overflow-hidden">
        {/* Left Toolbar / Variables Shelf */}
        <aside className="w-64 bg-white border-r border-slate-200 flex flex-col p-4 overflow-y-auto">
          <h3 className="text-xs font-semibold text-slate-500 uppercase tracking-wider mb-3">
            Dynamic Placeholders
          </h3>
          <p className="text-xs text-slate-500 mb-4">
            Click to place dynamic certificate elements onto the vector canvas.
          </p>

          <div className="space-y-2 mb-6">
            <button
              onClick={() => addPlaceholder('text', 'recipient_name', 'Recipient Name')}
              className="w-full flex items-center space-x-3 px-3 py-2.5 rounded-lg border border-slate-200 hover:border-indigo-500 hover:bg-indigo-50/50 text-slate-700 text-sm font-medium transition text-left"
            >
              <Type className="w-4 h-4 text-indigo-600" />
              <span>Recipient Name</span>
            </button>

            <button
              onClick={() => addPlaceholder('text', 'course_name', 'Course Name')}
              className="w-full flex items-center space-x-3 px-3 py-2.5 rounded-lg border border-slate-200 hover:border-indigo-500 hover:bg-indigo-50/50 text-slate-700 text-sm font-medium transition text-left"
            >
              <Sparkles className="w-4 h-4 text-amber-500" />
              <span>Course / Degree</span>
            </button>

            <button
              onClick={() => addPlaceholder('text', 'issue_date', 'Issue Date')}
              className="w-full flex items-center space-x-3 px-3 py-2.5 rounded-lg border border-slate-200 hover:border-indigo-500 hover:bg-indigo-50/50 text-slate-700 text-sm font-medium transition text-left"
            >
              <Layers className="w-4 h-4 text-emerald-600" />
              <span>Issue Date</span>
            </button>

            <button
              onClick={() => addPlaceholder('text', 'certificate_id', 'Certificate ID')}
              className="w-full flex items-center space-x-3 px-3 py-2.5 rounded-lg border border-slate-200 hover:border-indigo-500 hover:bg-indigo-50/50 text-slate-700 text-sm font-medium transition text-left"
            >
              <Type className="w-4 h-4 text-slate-600" />
              <span>Certificate ID</span>
            </button>

            <button
              onClick={() => addPlaceholder('qr_code', 'qr_code', 'QR Code')}
              className="w-full flex items-center space-x-3 px-3 py-2.5 rounded-lg border border-slate-200 hover:border-indigo-500 hover:bg-indigo-50/50 text-slate-700 text-sm font-medium transition text-left"
            >
              <QrCode className="w-4 h-4 text-indigo-600" />
              <span>Verification QR</span>
            </button>
          </div>

          <hr className="border-slate-200 mb-6" />

          <h3 className="text-xs font-semibold text-slate-500 uppercase tracking-wider mb-3">
            Template Background
          </h3>
          <label className="flex flex-col items-center justify-center p-4 border-2 border-dashed border-slate-300 rounded-lg hover:border-indigo-500 cursor-pointer bg-slate-50 hover:bg-indigo-50/20 transition">
            <Upload className="w-6 h-6 text-slate-400 mb-2" />
            <span className="text-xs font-medium text-slate-700">Upload Vector PDF / Image</span>
            <span className="text-[10px] text-slate-400 mt-1">PDF, PNG, JPG (up to 15MB)</span>
            <input
              type="file"
              accept=".pdf,.png,.jpg,.jpeg"
              onChange={handleFileUpload}
              className="hidden"
            />
          </label>
        </aside>

        {/* Central Canvas Viewport */}
        <main
          ref={containerRef}
          className="flex-1 bg-slate-200/70 p-8 flex items-center justify-center overflow-auto relative"
        >
          {errorMessage && (
            <div className="absolute top-4 left-8 right-8 z-20 flex items-center space-x-2 bg-rose-50 border border-rose-200 text-rose-700 px-4 py-2 rounded-lg text-sm shadow">
              <AlertCircle className="w-4 h-4" />
              <span>{errorMessage}</span>
            </div>
          )}

          {warningMessage && (
            <div className="absolute top-16 left-8 right-8 z-20 flex items-center space-x-2 bg-amber-50 border border-amber-200 text-amber-700 px-4 py-2 rounded-lg text-sm shadow">
              <AlertCircle className="w-4 h-4" />
              <span>{warningMessage}</span>
            </div>
          )}

          <div className="shadow-2xl rounded-sm overflow-hidden border border-slate-300 bg-white">
            <canvas ref={canvasRef} />
          </div>
        </main>

        {/* Right Property Inspector */}
        <aside className="w-80 bg-white border-l border-slate-200 flex flex-col p-5 overflow-y-auto">
          <h3 className="text-xs font-semibold text-slate-500 uppercase tracking-wider mb-4">
            Element Inspector
          </h3>

          {selectedElementId ? (
            <div className="space-y-4">
              <div>
                <label className="block text-xs font-medium text-slate-600 mb-1">Variable Key</label>
                <input
                  type="text"
                  value={activeElemProps.key || ''}
                  onChange={(e) => updateSelectedProperty('key', e.target.value)}
                  className="w-full px-3 py-1.5 text-sm bg-slate-50 border border-slate-300 rounded-lg focus:outline-none focus:ring-1 focus:ring-indigo-500"
                />
              </div>

              {activeElemProps.type !== 'qr_code' && (
                <>
                  <div>
                    <label className="block text-xs font-medium text-slate-600 mb-1">Sample Text</label>
                    <input
                      type="text"
                      value={activeElemProps.sampleValue || ''}
                      onChange={(e) => updateSelectedProperty('sampleValue', e.target.value)}
                      className="w-full px-3 py-1.5 text-sm border border-slate-300 rounded-lg focus:outline-none focus:ring-1 focus:ring-indigo-500"
                    />
                  </div>

                  <div>
                    <label className="block text-xs font-medium text-slate-600 mb-1">Font Family</label>
                    <select
                      value={activeElemProps.fontFamily || 'HELVETICA'}
                      onChange={(e) => updateSelectedProperty('fontFamily', e.target.value)}
                      className="w-full px-3 py-1.5 text-sm border border-slate-300 rounded-lg focus:outline-none focus:ring-1 focus:ring-indigo-500"
                    >
                      <option value="HELVETICA">Helvetica (Sans-Serif)</option>
                      <option value="TIMES_ROMAN">Times New Roman (Serif)</option>
                      <option value="COURIER">Courier (Monospace)</option>
                    </select>
                  </div>

                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="block text-xs font-medium text-slate-600 mb-1">Size (pt)</label>
                      <input
                        type="number"
                        min="8"
                        max="96"
                        value={activeElemProps.fontSize || 24}
                        onChange={(e) => updateSelectedProperty('fontSize', Number(e.target.value))}
                        className="w-full px-3 py-1.5 text-sm border border-slate-300 rounded-lg focus:outline-none focus:ring-1 focus:ring-indigo-500"
                      />
                    </div>
                    <div>
                      <label className="block text-xs font-medium text-slate-600 mb-1">Color</label>
                      <div className="flex items-center space-x-2">
                        <input
                          type="color"
                          value={activeElemProps.color || '#000000'}
                          onChange={(e) => updateSelectedProperty('color', e.target.value)}
                          className="w-8 h-8 rounded border border-slate-300 cursor-pointer"
                        />
                        <input
                          type="text"
                          value={activeElemProps.color || '#000000'}
                          onChange={(e) => updateSelectedProperty('color', e.target.value)}
                          className="flex-1 px-2 py-1 text-xs border border-slate-300 rounded focus:outline-none"
                        />
                      </div>
                    </div>
                  </div>

                  <div>
                    <label className="block text-xs font-medium text-slate-600 mb-1">Style & Alignment</label>
                    <div className="flex items-center space-x-1 border border-slate-200 p-1 rounded-lg">
                      <button
                        type="button"
                        onClick={() => {
                          const isBold = activeElemProps.fontStyle?.includes('BOLD');
                          const isItalic = activeElemProps.fontStyle?.includes('ITALIC');
                          let next = 'NORMAL';
                          if (!isBold && isItalic) next = 'BOLD_ITALIC';
                          else if (!isBold) next = 'BOLD';
                          else if (isItalic) next = 'ITALIC';
                          updateSelectedProperty('fontStyle', next);
                        }}
                        className={`p-1.5 rounded ${
                          activeElemProps.fontStyle?.includes('BOLD') ? 'bg-indigo-100 text-indigo-700' : 'text-slate-600 hover:bg-slate-100'
                        }`}
                      >
                        <Bold className="w-4 h-4" />
                      </button>

                      <button
                        type="button"
                        onClick={() => {
                          const isBold = activeElemProps.fontStyle?.includes('BOLD');
                          const isItalic = activeElemProps.fontStyle?.includes('ITALIC');
                          let next = 'NORMAL';
                          if (!isItalic && isBold) next = 'BOLD_ITALIC';
                          else if (!isItalic) next = 'ITALIC';
                          else if (isBold) next = 'BOLD';
                          updateSelectedProperty('fontStyle', next);
                        }}
                        className={`p-1.5 rounded ${
                          activeElemProps.fontStyle?.includes('ITALIC') ? 'bg-indigo-100 text-indigo-700' : 'text-slate-600 hover:bg-slate-100'
                        }`}
                      >
                        <Italic className="w-4 h-4" />
                      </button>

                      <div className="w-[1px] h-4 bg-slate-200 mx-1" />

                      <button
                        type="button"
                        onClick={() => updateSelectedProperty('alignment', 'LEFT')}
                        className={`p-1.5 rounded ${
                          activeElemProps.alignment === 'LEFT' ? 'bg-indigo-100 text-indigo-700' : 'text-slate-600 hover:bg-slate-100'
                        }`}
                      >
                        <AlignLeft className="w-4 h-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() => updateSelectedProperty('alignment', 'CENTER')}
                        className={`p-1.5 rounded ${
                          activeElemProps.alignment === 'CENTER' ? 'bg-indigo-100 text-indigo-700' : 'text-slate-600 hover:bg-slate-100'
                        }`}
                      >
                        <AlignCenter className="w-4 h-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() => updateSelectedProperty('alignment', 'RIGHT')}
                        className={`p-1.5 rounded ${
                          activeElemProps.alignment === 'RIGHT' ? 'bg-indigo-100 text-indigo-700' : 'text-slate-600 hover:bg-slate-100'
                        }`}
                      >
                        <AlignRight className="w-4 h-4" />
                      </button>
                    </div>
                  </div>
                </>
              )}

              <hr className="border-slate-200 my-4" />

              <button
                type="button"
                onClick={deleteSelectedElement}
                className="w-full flex items-center justify-center space-x-2 px-3 py-2 rounded-lg text-rose-600 hover:bg-rose-50 border border-rose-200 text-sm font-medium transition"
              >
                <Trash2 className="w-4 h-4" />
                <span>Delete Element</span>
              </button>
            </div>
          ) : (
            <div className="text-center py-12 text-slate-400 text-sm">
              <Layers className="w-8 h-8 mx-auto mb-2 opacity-50" />
              <p>Select any canvas element to customize its position, font, size, and styling.</p>
            </div>
          )}
        </aside>
      </div>

      {/* PDF Live Preview Modal */}
      {previewPdfBlobUrl && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-6">
          <div className="bg-white rounded-xl shadow-2xl w-full max-w-5xl h-[85vh] flex flex-col overflow-hidden">
            <div className="h-14 border-b border-slate-200 px-6 flex items-center justify-between">
              <div className="flex items-center space-x-2">
                <Eye className="w-5 h-5 text-indigo-600" />
                <h3 className="font-semibold text-slate-800">Live Vector PDFBox Preview</h3>
              </div>
              <button
                onClick={() => setPreviewPdfBlobUrl(null)}
                className="text-slate-500 hover:text-slate-800 text-sm font-medium px-3 py-1 rounded-lg hover:bg-slate-100 transition"
              >
                Close Preview
              </button>
            </div>
            <div className="flex-1 bg-slate-100 p-2">
              <iframe
                src={previewPdfBlobUrl}
                title="Certificate PDF Preview"
                className="w-full h-full rounded border border-slate-300"
              />
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
