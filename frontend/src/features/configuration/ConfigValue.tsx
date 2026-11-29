import { FormControlLabel, MenuItem, Switch, TextField } from '@mui/material';
import { humanize } from '@/utils/format';
import type { ConfigScope, EffectiveConfig } from '@/types/api';

export const SCOPE_LABEL: Record<ConfigScope, string> = {
  PLATFORM: 'Platform', ORGANIZATION: 'Organization', COMPANY: 'Company', STORE: 'Store', USER: 'My preference',
};

type Definition = Pick<EffectiveConfig, 'dataType' | 'allowedValues' | 'minValue' | 'maxValue'>;

export function displayConfigValue(value: unknown, type: EffectiveConfig['dataType']): string {
  if (value === null || value === undefined) return '';
  if (type === 'BOOLEAN') return value ? 'Yes' : 'No';
  if (type === 'ENUM' && typeof value === 'string') return humanize(value);
  if (Array.isArray(value)) return value.join(', ');
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

/** Editor state: JSON settings are edited as text, everything else as the value itself. */
export interface EditorState {
  value: unknown;
  jsonText: string;
}

export function initialEditorState(config: Definition & { value: unknown }): EditorState {
  return { value: config.value, jsonText: config.dataType === 'JSON' ? JSON.stringify(config.value) : '' };
}

/** Converts the editor state to the value sent to the API, or returns an error message. */
export function toPayload(config: Definition, state: EditorState): { value: unknown } | { error: string } {
  switch (config.dataType) {
    case 'INTEGER':
    case 'DECIMAL': {
      const n = Number(state.value);
      if (state.value === '' || state.value === null || Number.isNaN(n)) return { error: 'Enter a number' };
      if (config.dataType === 'INTEGER' && !Number.isInteger(n)) return { error: 'Enter a whole number' };
      return { value: n };
    }
    case 'JSON':
      try {
        return { value: JSON.parse(state.jsonText) };
      } catch {
        return { error: 'Enter valid JSON' };
      }
    default:
      return { value: state.value };
  }
}

export function ValueEditor({ config, state, onChange, disabled }: {
  config: Definition; state: EditorState; onChange: (s: EditorState) => void; disabled?: boolean;
}) {
  const set = (value: unknown) => onChange({ ...state, value });
  switch (config.dataType) {
    case 'BOOLEAN':
      return <FormControlLabel control={<Switch checked={!!state.value} onChange={(e) => set(e.target.checked)} disabled={disabled} />}
        label={state.value ? 'Yes' : 'No'} />;
    case 'ENUM':
      return (
        <TextField select label="Value" value={String(state.value ?? '')} onChange={(e) => set(e.target.value)} disabled={disabled}>
          {(config.allowedValues ?? []).map((v) => <MenuItem key={v} value={v}>{humanize(v)}</MenuItem>)}
        </TextField>
      );
    case 'INTEGER':
    case 'DECIMAL':
      return (
        <TextField label="Value" type="number" value={String(state.value ?? '')} onChange={(e) => set(e.target.value)} disabled={disabled}
          helperText={[config.minValue != null && `min ${config.minValue}`, config.maxValue != null && `max ${config.maxValue}`].filter(Boolean).join(' · ')}
          slotProps={{ htmlInput: { min: config.minValue ?? undefined, max: config.maxValue ?? undefined, step: config.dataType === 'INTEGER' ? 1 : 'any' } }} />
      );
    case 'JSON':
      return <TextField label="Value (JSON)" value={state.jsonText} onChange={(e) => onChange({ ...state, jsonText: e.target.value })}
        multiline minRows={2} disabled={disabled} />;
    default:
      return <TextField label="Value" value={String(state.value ?? '')} onChange={(e) => set(e.target.value)} disabled={disabled} />;
  }
}
