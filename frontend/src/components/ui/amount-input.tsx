import * as React from 'react';
import { useTranslation } from 'react-i18next';
import { Input } from '@/components/ui/input';
import { formatAmountInput, parseAmountInput, positionAfter, significantBefore } from '@/lib/amount';

type Props = Omit<React.InputHTMLAttributes<HTMLInputElement>, 'value' | 'onChange' | 'type'> & {
  /** The plain amount, as the API takes it ("13000000.50"). */
  value: string | number | null | undefined;
  onChange: (raw: string) => void;
};

/** An amount field that shows thousands separators as the user types and hands back the plain amount. */
export const AmountInput = React.forwardRef<HTMLInputElement, Props>(({ value, onChange, ...props }, ref) => {
  const { i18n } = useTranslation();
  const lng = i18n.language;
  const inner = React.useRef<HTMLInputElement | null>(null);
  const caret = React.useRef<number | null>(null);
  const shown = formatAmountInput(value, lng);

  React.useLayoutEffect(() => {
    const el = inner.current;
    if (caret.current === null || !el || document.activeElement !== el) return;
    const at = positionAfter(el.value, caret.current, lng);
    caret.current = null;
    el.setSelectionRange(at, at);
  });

  return (
    <Input
      {...props}
      ref={(el) => {
        inner.current = el;
        if (typeof ref === 'function') ref(el);
        else if (ref) ref.current = el;
      }}
      type="text"
      inputMode="decimal"
      autoComplete="off"
      value={shown}
      onChange={(e) => {
        caret.current = significantBefore(e.target.value, e.target.selectionStart ?? e.target.value.length, lng);
        onChange(parseAmountInput(e.target.value, lng));
      }}
    />
  );
});
AmountInput.displayName = 'AmountInput';
