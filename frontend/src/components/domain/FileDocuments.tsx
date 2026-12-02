import * as React from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Download, Paperclip, Trash2, Upload } from 'lucide-react';
import { files } from '@/api/endpoints';
import type { FileDocumentRow } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { useErrorText } from '@/hooks/useErrorText';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { toast } from '@/components/ui/toast';
import { formatInstant } from '@/lib/time';

function formatSize(bytes: number): string {
  return bytes >= 1024 * 1024 ? `${(bytes / (1024 * 1024)).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

function useDownload(fileId: string) {
  const errorText = useErrorText();
  return (d: FileDocumentRow) => void files.downloadDocument(fileId, d).catch((e) => toast({ title: errorText(e), tone: 'destructive' }));
}

/**
 * Review documents of a file (ToR, specifications, draft tender documents).
 * Officers attach them while the file is open, declaring that they hold no bid content.
 */
export function FileDocumentsCard({ fileId, canEdit }: { fileId: string; canEdit: boolean }) {
  const { t, i18n } = useTranslation();
  const inputRef = React.useRef<HTMLInputElement>(null);
  const [declared, setDeclared] = React.useState(false);
  const q = useQuery({ queryKey: ['file-documents', fileId], queryFn: () => files.documents(fileId) });
  const inv = [['file-documents', fileId]];
  const upload = useMutate((file: File) => files.uploadDocument(fileId, file), {
    invalidate: inv, success: t('fileDocuments.added'), onSuccess: () => setDeclared(false),
  });
  const remove = useMutate((docId: string) => files.deleteDocument(fileId, docId), { invalidate: inv });
  const download = useDownload(fileId);
  const list = q.data ?? [];
  return (
    <Card className="lg:col-span-3">
      <CardHeader><CardTitle>{t('fileDocuments.title')}</CardTitle></CardHeader>
      <CardContent className="grid gap-3">
        <p className="text-xs text-muted-foreground">{t('fileDocuments.hint')}</p>
        {list.length === 0 ? <p className="text-sm text-muted-foreground">{t('fileDocuments.none')}</p> : (
          <ul className="grid gap-2">
            {list.map((d) => (
              <li key={d.id} className="flex flex-wrap items-center gap-2 rounded-md border p-2 text-sm">
                <Paperclip className="h-4 w-4 text-muted-foreground" aria-hidden />
                <span className="min-w-0 flex-1 truncate">{d.fileName}</span>
                <span className="text-xs text-muted-foreground">
                  {formatSize(d.sizeBytes)} · {d.uploadedByName ?? ''} · {formatInstant(d.uploadedAt, i18n.language)}
                </span>
                <Button size="sm" variant="ghost" aria-label={`${t('requests.download')}: ${d.fileName}`} onClick={() => download(d)}>
                  <Download className="h-4 w-4" aria-hidden />
                </Button>
                {canEdit && (
                  <Button size="sm" variant="ghost" aria-label={`${t('requests.removeDocument')}: ${d.fileName}`} onClick={() => remove.mutate(d.id)}>
                    <Trash2 className="h-4 w-4" aria-hidden />
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}
        {canEdit && (
          <div className="grid gap-2 rounded-md border border-dashed p-3">
            <div className="flex items-start gap-2">
              <Checkbox id="fd-declare" checked={declared} onCheckedChange={(v) => setDeclared(v === true)} />
              <Label htmlFor="fd-declare" className="font-normal leading-snug">{t('fileDocuments.declaration')}</Label>
            </div>
            <input ref={inputRef} type="file" className="sr-only" aria-label={t('fileDocuments.add')}
              accept=".pdf,.doc,.docx,.xlsx,.jpg,.jpeg,.png"
              onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ''; }} />
            <Button size="sm" className="justify-self-start" disabled={!declared || upload.isPending} onClick={() => inputRef.current?.click()}>
              <Upload className="h-4 w-4" aria-hidden />{t('fileDocuments.add')}
            </Button>
          </div>
        )}
      </CardContent>
    </Card>
  );
}

/** Compact list of a file's review documents, for the session agenda. */
export function FileDocumentLinks({ fileId }: { fileId: string }) {
  const { t } = useTranslation();
  const q = useQuery({ queryKey: ['file-documents', fileId], queryFn: () => files.documents(fileId) });
  const download = useDownload(fileId);
  if (!q.data?.length) return null;
  return (
    <div className="flex flex-wrap items-center gap-2 border-t px-3 py-2 text-xs">
      <span className="text-muted-foreground">{t('fileDocuments.title')}:</span>
      {q.data.map((d) => (
        <Button key={d.id} size="sm" variant="ghost" className="h-auto px-1 py-0 text-xs text-primary underline" onClick={() => download(d)}>
          <Paperclip className="h-3 w-3" aria-hidden />{d.fileName}
        </Button>
      ))}
    </div>
  );
}
