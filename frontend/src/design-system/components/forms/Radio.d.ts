import * as React from 'react';

export interface RadioOption { value: string; label: string; description?: string; disabled?: boolean; }
export interface RadioProps {
  name: string;
  options: Array<string | RadioOption>;
  value?: string;
  onChange?: (value: string) => void;
  direction?: 'row' | 'column';
  disabled?: boolean;
  'aria-label'?: string;
  /** FE-UI-P4 (FE-UI-D39): ID of a group message, e.g. "Chọn một kết quả". */
  'aria-describedby'?: string;
  /** FE-UI-P4 (FE-UI-D39): name the group by a visible legend. */
  'aria-labelledby'?: string;
  'aria-invalid'?: boolean;
  style?: React.CSSProperties;
}

export function Radio(props: RadioProps): JSX.Element;
