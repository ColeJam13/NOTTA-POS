import { Settings as SettingsIcon } from 'lucide-react';
import Logo from '../../components/Logo';
import { useStaff } from '../../context/StaffContext';
import { canOpenScreen, ROLE_LABELS } from '../../utils/roles';
import './Home.css';

// The landing buttons, in reading order
const HOME_BUTTONS = [
  { view: 'floorMap', label: 'FLOOR MAP' },
  { view: 'activeTables', label: 'TABLES' },
  { view: 'quickOrders', label: 'QUICK ORDERS' },
  { view: 'activeOrders', label: 'ACTIVE ORDERS' },
  { view: 'createOrder', label: 'CREATE ORDER' },
  { view: 'eightySix', label: '86 BOARD' },
  { view: 'financials', label: 'FINANCIALS' },
  { view: 'challenges', label: 'CHALLENGES' },
  { view: 'staff', label: 'STAFF' }
];

/**
 * The landing screen: who is signed in, and a button for each screen their role may open.
 *
 * @param {Function} setCurrentView - Opens a screen
 * @param {boolean} [pinJustChanged] - True right after this person chose a new PIN. App.jsx turns it
 *                                     off when they leave Home, so the line is seen once.
 */
function Home({ setCurrentView, pinJustChanged = false }) {
  const { staff, signOut } = useStaff();          // Who is signed in

  return (
    <div className="home-page">
      {/* Home has no nav bar, so it says who is signed in and offers SIGN OUT itself */}
      {staff && (
        <div className="home-signed-in">
          <span>Signed in as <strong>{staff.name}</strong> ({ROLE_LABELS[staff.role] || staff.role})</span>
          {/* The gear opens Settings, for those whose role may (managers). It is up here,
              as in the nav bar, and not a tenth big button: nine fill the screen. */}
          {canOpenScreen(staff.role, 'settings') && (
            <button className="home-settings" aria-label="Settings" title="Settings" onClick={() => setCurrentView('settings')}>
              <SettingsIcon size={16} />
            </button>
          )}
          <button className="home-sign-out" onClick={signOut}>SIGN OUT</button>
        </div>
      )}

      <div className="logo-container">
        {/* The picture in 8-Bit; the name as text in a template with no artwork (see Logo) */}
        <Logo pictureClassName="home-logo" size="large" />
      </div>
      
      {/* Choosing a PIN used to end with the app simply opening, which looked the same as if
          nothing had been saved. role="status": a screen reader reads it out. */}
      {pinJustChanged && (
        <p className="home-notice" role="status">Your new PIN is set. Use it from now on.</p>
      )}

      <div className="home-buttons">
        {/* Only the screens this person's role may open are offered (see utils/roles.js) */}
        {HOME_BUTTONS.filter(button => canOpenScreen(staff?.role, button.view)).map(button => (
          <button key={button.view} className="landing-btn" onClick={() => setCurrentView(button.view)}>
            {button.label}
          </button>
        ))}
      </div>
    </div>
  );
}

export default Home;