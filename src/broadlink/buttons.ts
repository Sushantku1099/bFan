// BedFan remote button definitions (shared by Remote + Settings screens).
// The RM4 Pro only does RF (433.92 MHz); the IR path is disabled.

export type ButtonName =
  | 'POWER'
  | 'SPEED_PLUS'
  | 'SPEED_MINUS'
  | 'TIMER_4H'
  | 'TIMER_9H'
  | 'ESC';

export interface ButtonDef {
  name: ButtonName;
  label: string;
  sub?: string;
  big?: boolean;
}

export const BUTTONS: ButtonDef[] = [
  { name: 'POWER', label: 'Power', big: true },
  { name: 'SPEED_PLUS', label: 'Speed', sub: '+', big: false },
  { name: 'SPEED_MINUS', label: 'Speed', sub: '−', big: false },
  { name: 'TIMER_4H', label: 'Timer', sub: '4H', big: false },
  { name: 'TIMER_9H', label: 'Timer', sub: '9H', big: false },
  { name: 'ESC', label: 'ESC', big: false },
];

export const BUTTON_NAMES: ButtonName[] = BUTTONS.map((b) => b.name);

export const DEFAULT_FREQUENCY_MHZ = 433.92;
export const DEFAULT_REPEAT_COUNT = 3;
export const SEND_GAP_MS = 150;
