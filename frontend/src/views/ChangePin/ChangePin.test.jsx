import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import ChangePin from './ChangePin';

/**
 * Behavior tests for the "choose a new PIN" screen.
 *
 * WHAT: Taps PINs through the steps against a fake backend and checks what is
 *       sent and what the screen says. A test that gives the screen signInPin is
 *       the path straight after signing in (two steps); one that does not is the
 *       path after a page reload (three steps, the current PIN first).
 * WHY:  This is the only way past the starter PIN. A slip here (sending the
 *       wrong digits, accepting two PINs that differ) would lock the first
 *       manager out of a new restaurant's POS.
 *
 * The fake backend works the same way as in SignIn.test.jsx: global.fetch is
 * replaced with a function that returns canned JSON.
 */

let changesSent;      // every { currentPin, newPin } the screen sent to the backend
let answer;           // what the fake backend answers: { status, body }, 'offline' to fail the request,
                      // or 'follow the rules' to decide as StaffService.changeOwnPin does
const REAL_PIN = '1234';                // The PIN the person really has, for 'follow the rules'

// The real backend's rules for a change of PIN, in the order it checks them
const followTheRules = ({ currentPin, newPin }) => {
  const refuse = (message) => ({ status: 409, body: { message } });
  if (currentPin !== REAL_PIN) return refuse('That is not your current PIN.');
  if (newPin === '1234') return refuse('1234 is the starter PIN and cannot be used. Pick a different one.');
  return { status: 200, body: { ...firstManager, mustChangePin: false } };
};

const firstManager = { staffId: 1, name: 'Manager', role: 'manager', isActive: true, mustChangePin: true };

beforeEach(() => {
  changesSent = [];
  answer = { status: 200, body: { ...firstManager, mustChangePin: false } };

  global.fetch = vi.fn(async (url, options = {}) => {
    const path = url.replace('http://localhost:8080', '');
    if (options.method === 'PUT' && path === '/api/staff/me/pin') {
      changesSent.push(JSON.parse(options.body));
      if (answer === 'offline') throw new TypeError('Failed to fetch');
      const { status, body } = answer === 'follow the rules' ? followTheRules(changesSent.at(-1)) : answer;
      return { ok: status < 300, status, json: async () => body };
    }
    throw new Error(`Unexpected request in test: ${path}`);
  });
});

afterEach(() => {
  vi.restoreAllMocks();
});

// Tap a PIN on the pad, one digit at a time
const typePin = async (pin) => {
  for (const digit of pin) {
    await userEvent.click(screen.getByRole('button', { name: digit }));
  }
};
const ASK_FOR_CURRENT = 'First, enter the PIN you signed in with.';
const heading = () => screen.getByRole('heading').textContent;
const filledDots = () => document.querySelectorAll('.pin-dot.filled').length;

// ============================================================================
// The defect of 2026-12-21: what the owner typed on his own server
// ============================================================================
// He signed in with 1234, read "Choose a PIN of your own", and typed the PIN he
// wanted, 5678. The pad was asking for his CURRENT PIN and took 5678 for that
// without a word. Every message after it was about the wrong thing, and nothing
// was saved. The four PINs he typed were 5678, 5678, 1234, 1234.

test('straight after signing in, the first two of the four PINs the owner typed are all it takes', async () => {
  answer = 'follow the rules';
  const onPinChanged = vi.fn();
  render(<ChangePin staff={firstManager} signInPin="1234" onPinChanged={onPinChanged} onSignOut={vi.fn()} />);

  // The sentence and the pad ask for the same thing
  expect(screen.getByText(/Choose a PIN of your own/)).toBeInTheDocument();
  expect(heading()).toBe('CHOOSE A NEW PIN');
  await typePin('5678');

  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('5678');

  // The backend still gets its proof: the PIN that was typed to sign in
  await waitFor(() => expect(onPinChanged).toHaveBeenCalledWith({ ...firstManager, mustChangePin: false }));
  expect(changesSent).toEqual([{ currentPin: '1234', newPin: '5678' }]);
});

test('after a reload, the same four PINs are answered with what is really wrong at each step', async () => {
  answer = 'follow the rules';
  const onPinChanged = vi.fn();
  render(<ChangePin staff={firstManager} onPinChanged={onPinChanged} onSignOut={vi.fn()} />);

  // The page no longer knows the PIN, so it asks for it, and asks for nothing else
  expect(heading()).toBe(ASK_FOR_CURRENT);
  expect(screen.queryByText(/choose a/i)).not.toBeInTheDocument();
  await typePin('5678');                                            // Meant as the new PIN

  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('5678');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(
    'That is the same as the PIN you entered as your current one. Start again if you mixed them up.'
  ));

  // Carrying on instead of starting again: the backend turns the change down, and the
  // screen says that nothing was saved and which PIN to begin with
  await typePin('1234');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('1234');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(
    'That is not your current PIN. Nothing was changed.'
  ));
  expect(heading()).toBe(ASK_FOR_CURRENT);
  expect(onPinChanged).not.toHaveBeenCalled();
});

test('after a reload it asks for the current PIN, the new PIN, and the new PIN again, then sends both', async () => {
  const onPinChanged = vi.fn();
  render(<ChangePin staff={firstManager} onPinChanged={onPinChanged} onSignOut={vi.fn()} />);

  expect(heading()).toBe(ASK_FOR_CURRENT);
  expect(screen.getByText('Step 1 of 3')).toBeInTheDocument();
  await typePin('1234');

  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  expect(screen.getByText('Step 2 of 3')).toBeInTheDocument();
  expect(screen.getByText(/You signed in with the starter PIN/)).toBeInTheDocument();     // Why it is here, now that it is the time to choose
  expect(filledDots()).toBe(0);                                     // The pad emptied itself for the next PIN
  expect(screen.getByRole('alert')).toBeEmptyDOMElement();          // Nothing was sent, so nothing says "Saving..."
  await typePin('4821');

  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  expect(screen.getByText('Step 3 of 3')).toBeInTheDocument();
  expect(changesSent).toEqual([]);                                  // Nothing is sent until the new PIN has been typed twice
  await typePin('4821');

  await waitFor(() => expect(changesSent).toEqual([{ currentPin: '1234', newPin: '4821' }]));
  await waitFor(() => expect(onPinChanged).toHaveBeenCalledWith({ ...firstManager, mustChangePin: false }));
});

test('when the two new PINs differ, nothing is sent and it asks for a new PIN again', async () => {
  const onPinChanged = vi.fn();
  render(<ChangePin staff={firstManager} onPinChanged={onPinChanged} onSignOut={vi.fn()} />);

  await typePin('1234');
  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('4812');                                            // Two digits swapped

  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  expect(screen.getByRole('alert')).toHaveTextContent('Those two did not match. Choose a new PIN.');
  expect(changesSent).toEqual([]);
  expect(onPinChanged).not.toHaveBeenCalled();

  // The current PIN does not have to be typed again: choosing and confirming is enough
  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('4821');
  await waitFor(() => expect(changesSent).toEqual([{ currentPin: '1234', newPin: '4821' }]));
});

test('a new PIN that is the same as the current one is turned away without asking the backend', async () => {
  render(<ChangePin staff={firstManager} onPinChanged={vi.fn()} onSignOut={vi.fn()} />);

  await typePin('1234');
  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('1234');

  await waitFor(() =>
    expect(screen.getByRole('alert')).toHaveTextContent('That is the same as the PIN you entered as your current one.')
  );
  expect(heading()).toBe('CHOOSE A NEW PIN');                       // Still on the same step
  expect(changesSent).toEqual([]);
});

test('when the backend refuses, its message is shown and the screen starts again from the current PIN', async () => {
  answer = { status: 409, body: { message: 'That is not your current PIN.' } };
  const onPinChanged = vi.fn();
  render(<ChangePin staff={firstManager} onPinChanged={onPinChanged} onSignOut={vi.fn()} />);

  await typePin('9999');
  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('4821');

  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('That is not your current PIN.'));
  expect(heading()).toBe(ASK_FOR_CURRENT);
  expect(onPinChanged).not.toHaveBeenCalled();

  // Typing again clears the message, and the second try goes through with the right PIN
  answer = { status: 200, body: { ...firstManager, mustChangePin: false } };
  await typePin('1');
  expect(screen.getByRole('alert')).toBeEmptyDOMElement();
  await typePin('234');
  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('4821');

  await waitFor(() => expect(onPinChanged).toHaveBeenCalled());
  expect(changesSent).toEqual([
    { currentPin: '9999', newPin: '4821' },
    { currentPin: '1234', newPin: '4821' }
  ]);
});

test('when the backend cannot be reached, the screen says so and can be tried again', async () => {
  vi.spyOn(console, 'error').mockImplementation(() => {});    // The failure is logged on purpose - keep the test output clean
  answer = 'offline';
  render(<ChangePin staff={firstManager} onPinChanged={vi.fn()} onSignOut={vi.fn()} />);

  await typePin('1234');
  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('4821');

  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Cannot reach the server'));
  expect(heading()).toBe(ASK_FOR_CURRENT);
  expect(screen.getByRole('button', { name: '1' })).toBeEnabled();  // The pad is usable again
});

test('straight after signing in there are two steps, and typing the starter PIN as the new one is named as that', async () => {
  render(<ChangePin staff={firstManager} signInPin="1234" onPinChanged={vi.fn()} onSignOut={vi.fn()} />);

  expect(screen.getByText('Step 1 of 2')).toBeInTheDocument();
  await typePin('1234');                                            // Thinks the old PIN is wanted first

  // This person was not asked for a current PIN here, so the message does not speak of one
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('That is the PIN you signed in with. Choose a different one.'));
  expect(heading()).toBe('CHOOSE A NEW PIN');

  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  expect(screen.getByText('Step 2 of 2')).toBeInTheDocument();
  // The sentence that says to choose is gone: this step is for typing it again
  expect(screen.queryByText(/Choose a PIN of your own/)).not.toBeInTheDocument();
});

test('straight after signing in, a refusal goes back to choosing, and the current PIN is still not asked for', async () => {
  answer = { status: 409, body: { message: 'That PIN is already in use. Pick a different one.' } };
  const onPinChanged = vi.fn();
  render(<ChangePin staff={firstManager} signInPin="1234" onPinChanged={onPinChanged} onSignOut={vi.fn()} />);

  await typePin('1111');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('1111');

  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('That PIN is already in use. Pick a different one.'));
  expect(heading()).toBe('CHOOSE A NEW PIN');                       // The message and the pad ask for the same thing

  answer = 'follow the rules';
  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('4821');
  await waitFor(() => expect(onPinChanged).toHaveBeenCalled());
  expect(changesSent.at(-1)).toEqual({ currentPin: '1234', newPin: '4821' });
});

test('START AGAIN after a mix-up forgets everything typed, and the right order then works', async () => {
  answer = 'follow the rules';
  const onPinChanged = vi.fn();
  render(<ChangePin staff={firstManager} onPinChanged={onPinChanged} onSignOut={vi.fn()} />);

  await typePin('5678');                                            // The new PIN, a step too early
  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('5678');
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Start again if you mixed them up.'));
  await typePin('56');                                              // Half of another try

  await userEvent.click(screen.getByRole('button', { name: 'START AGAIN' }));

  expect(heading()).toBe(ASK_FOR_CURRENT);
  expect(filledDots()).toBe(0);                                     // The half-typed PIN went too
  expect(screen.getByRole('alert')).toBeEmptyDOMElement();

  await typePin('1234');
  await waitFor(() => expect(heading()).toBe('CHOOSE A NEW PIN'));
  await typePin('5678');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('5678');
  await waitFor(() => expect(onPinChanged).toHaveBeenCalled());
  expect(changesSent).toEqual([{ currentPin: '1234', newPin: '5678' }]);      // The mix-up never reached the backend, so it is not a wrong PIN
});

test('START AGAIN is switched off while the change is being saved', async () => {
  let finish;
  global.fetch = vi.fn(() => new Promise(resolve => { finish = resolve; }));      // A backend that is taking its time
  render(<ChangePin staff={firstManager} signInPin="1234" onPinChanged={vi.fn()} onSignOut={vi.fn()} />);

  expect(screen.getByRole('button', { name: 'START AGAIN' })).toBeEnabled();
  await typePin('4821');
  await waitFor(() => expect(heading()).toBe('ENTER THE NEW PIN AGAIN'));
  await typePin('4821');

  await waitFor(() => expect(screen.getByRole('button', { name: 'START AGAIN' })).toBeDisabled());
  expect(screen.getByRole('alert')).toHaveTextContent('Saving...');
  expect(screen.getByRole('button', { name: 'SIGN OUT' })).toBeEnabled();         // The way out is never closed

  finish({ ok: false, status: 409, json: async () => ({ message: 'That PIN is already in use. Pick a different one.' }) });
  await waitFor(() => expect(screen.getByRole('button', { name: 'START AGAIN' })).toBeEnabled());
});

test('SIGN OUT is offered, for someone who is not the person signed in', async () => {
  const onSignOut = vi.fn();
  render(<ChangePin staff={firstManager} onPinChanged={vi.fn()} onSignOut={onSignOut} />);

  await userEvent.click(screen.getByRole('button', { name: 'SIGN OUT' }));

  expect(onSignOut).toHaveBeenCalled();
  expect(changesSent).toEqual([]);
});
