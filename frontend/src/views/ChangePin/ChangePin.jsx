import { useState, useCallback } from 'react';
import Logo from '../../components/Logo';
import PinPad from '../../components/PinPad';
import { apiFetch } from '../../services/api';
import './ChangePin.css';

// The three things the pad can ask for. The first is only asked when the page no longer
// knows the PIN that was typed to sign in (see below).
const STEPS = {
  current: 'First, enter the PIN you signed in with.',
  choose: 'CHOOSE A NEW PIN',
  confirm: 'ENTER THE NEW PIN AGAIN'
};

/**
 * The "choose a new PIN" screen.
 *
 * WHEN IT IS SHOWN: when the signed-in person must change their PIN before
 * doing anything else (staff.mustChangePin). Today that is the first manager
 * of a new database, who signs in with the starter PIN 1234. App.jsx shows this
 * screen in place of the whole app, and the backend refuses every other
 * request from that person until a new PIN is set, so this is not just a
 * screen in the way.
 *
 * HOW: the same pad as sign-in, two or three times.
 *   1. The current PIN, only if this page does not know it. The backend wants it
 *      with every change, as proof that the person choosing the new PIN is the
 *      person who owns the old one. Straight after signing in the page does know it
 *      (signInPin: it was typed seconds ago), so it is sent along and not asked for.
 *      After a page reload it is gone, because it is kept in memory only.
 *   2. The new PIN.
 *   3. The new PIN again, because the digits are never shown and a slip here
 *      would lock the person out of their own sign-in.
 * Only then is anything sent. If the backend refuses (the current PIN was
 * wrong, the new one is taken), its message is shown and the screen starts
 * again from its first step.
 *
 * ONE INSTRUCTION AT A TIME: the screen used to say "Choose a PIN of your own" over
 * a pad that was asking for the current one. The owner did what the sentence said
 * (2026-12-21), and every message after that was about the wrong thing. So the words
 * above the pad only ever ask for what the pad is about to take.
 *
 * The PINs typed here are held in this component only until the request is sent
 * or the screen starts again.
 *
 * @param {Object} staff - The signed-in person: { name, mustChangePin, ... }
 * @param {string|null} [signInPin] - The PIN they typed to sign in, if the page still has it. App.jsx keeps it, and forgets it.
 * @param {Function} onPinChanged - Called with the person as the backend now has them (mustChangePin false)
 * @param {Function} onSignOut - Called when they tap SIGN OUT instead
 */
function ChangePin({ staff, signInPin = null, onPinChanged, onSignOut }) {
  // The steps this person has to do, in order. Two if the page knows the current PIN, three if not.
  const steps = signInPin ? ['choose', 'confirm'] : ['current', 'choose', 'confirm'];
  const firstStep = steps[0];

  const [step, setStep] = useState(firstStep);
  const [typedCurrentPin, setTypedCurrentPin] = useState('');       // Only used when it had to be asked for
  const [newPin, setNewPin] = useState('');
  const [message, setMessage] = useState('');
  const [saving, setSaving] = useState(false);                      // True while the backend is being asked

  // Counts the fresh starts. It is the pad's "key": when a key changes, React throws the old
  // pad away and draws a new one, so digits typed before START AGAIN do not stay in the dots.
  const [attempt, setAttempt] = useState(0);

  const currentPin = signInPin || typedCurrentPin;

  // Back to the first step, forgetting what was typed, with a reason shown under the dots ('' for none)
  const startAgain = useCallback((reason) => {
    setTypedCurrentPin('');
    setNewPin('');
    setStep(firstStep);
    setMessage(reason);
    setAttempt(count => count + 1);
  }, [firstStep]);

  // Send both PINs to the backend
  const sendChange = useCallback(async (current, chosen) => {
    setSaving(true);
    try {
      const response = await apiFetch('/api/staff/me/pin', {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ currentPin: current, newPin: chosen })
      });

      if (response.ok) {
        onPinChanged(await response.json());
        return;
      }

      // The backend says why in "message": wrong current PIN, PIN already in use, too many tries
      const error = await response.json().catch(() => null);
      const reason = error?.message || 'Could not change the PIN. Try again.';

      // With three steps, going back means the pad asks for the CURRENT PIN next, under a reason
      // that may well say "pick a different one". Say outright that nothing was saved, so nobody
      // answers the reason instead of the pad.
      startAgain(firstStep === 'current' ? `${reason} Nothing was changed.` : reason);
    } catch (error) {
      console.error('Change PIN error:', error);
      startAgain('Cannot reach the server. Check that the backend is running.');
    } finally {
      setSaving(false);
    }
  }, [firstStep, onPinChanged, startAgain]);

  // The pad has four digits: what they mean depends on the step. Only the last step asks
  // the backend anything; it hands the pad the promise, so the pad shows "Saving..." and
  // waits. The others return nothing and the pad simply empties for the next PIN.
  const handlePin = useCallback((pin) => {
    if (step === 'current') {
      setTypedCurrentPin(pin);
      setStep('choose');
      return;
    }

    if (step === 'choose') {
      if (pin === currentPin) {
        // No need to ask the backend: the same PIN again is not a change. Which mistake it is
        // depends on where the current PIN came from. If it was typed on this screen, it may
        // have been the new PIN, typed a step too early.
        setMessage(signInPin
          ? 'That is the PIN you signed in with. Choose a different one.'
          : 'That is the same as the PIN you entered as your current one. Start again if you mixed them up.');
        return;
      }
      setNewPin(pin);
      setStep('confirm');
      return;
    }

    // step === 'confirm'
    if (pin !== newPin) {
      setNewPin('');
      setStep('choose');
      setMessage('Those two did not match. Choose a new PIN.');
      return;
    }
    return sendChange(currentPin, pin);
  }, [step, signInPin, currentPin, newPin, sendChange]);

  const clearMessage = useCallback(() => setMessage(''), []);

  return (
    <div className="change-pin-page">
      <Logo pictureClassName="change-pin-logo" size="small" />

      <div className="change-pin-ask">
        <p className="change-pin-step">Step {steps.indexOf(step) + 1} of {steps.length}</p>

        <h2>{STEPS[step]}</h2>

        {/* Why this screen is here, only on the step that does what the sentence says */}
        {step === 'choose' && staff?.mustChangePin && (
          <p className="change-pin-why">
            You signed in with the starter PIN. Choose a PIN of your own to continue.
          </p>
        )}
      </div>

      <PinPad key={attempt} message={message} onComplete={handlePin} onEdit={clearMessage} busyText="Saving..." />

      <div className="change-pin-ways-out">
        {/* For someone who has lost track, or typed the right PIN at the wrong step.
            Not while the change is being saved: it is too late to take back. */}
        <button className="change-pin-start-again" onClick={() => startAgain('')} disabled={saving}>
          START AGAIN
        </button>

        {/* The way out for someone who is not the person signed in */}
        <button className="change-pin-sign-out" onClick={onSignOut}>
          SIGN OUT
        </button>
      </div>
    </div>
  );
}

export default ChangePin;
