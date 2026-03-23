import React, { useState, useEffect } from 'react';
import { Home, BarChart2, Settings, Wifi } from 'lucide-react';
import Tracker from './components/Tracker';
import Dashboard from './components/Dashboard';

// Mock Settings Component
const SettingsView = () => {
  const clearHistory = () => {
    if (confirm('Clear all history?')) {
      localStorage.removeItem('wifi_sessions');
      window.location.reload();
    }
  };

  return (
    <div className="flex flex-col gap-4 p-4 text-center text-gray-400">
      <div className="card glass-card p-4">
        <h3 className="text-white text-lg font-bold mb-2">About</h3>
        <p>Daily WiFi Tracker v1.0.0</p>
        <p className="mt-2 text-sm text-gray-500">
          Tracks your WiFi connection time. Note that due to browser privacy restrictions, you must manually specify which network you are tracking.
        </p>
      </div>
      <div className="card glass-card p-4">
        <h3 className="text-white text-lg font-bold mb-2">Reset Data</h3>
        <button
          onClick={clearHistory}
          className="w-full btn bg-red-600/20 text-red-500 border border-red-500"
        >
          Clear History
        </button>
      </div>
    </div>
  );
};

function App() {
  const [activeTab, setActiveTab] = useState('home');
  const [sessions, setSessions] = useState([]);
  const [showInstallPrompt, setShowInstallPrompt] = useState(false);
  const [deferredPrompt, setDeferredPrompt] = useState(null);

  // Load initial data
  useEffect(() => {
    const saved = localStorage.getItem('wifi_sessions');
    if (saved) {
      try {
        setSessions(JSON.parse(saved));
      } catch (e) {
        console.error("Failed to load sessions", e);
      }
    }

    // PWA Install Prompt Logic
    const handleBeforeInstallPrompt = (e) => {
      e.preventDefault();
      setDeferredPrompt(e);
      setShowInstallPrompt(true);
    };

    window.addEventListener('beforeinstallprompt', handleBeforeInstallPrompt);

    return () => {
      window.removeEventListener('beforeinstallprompt', handleBeforeInstallPrompt);
    };
  }, []);

  const handleSessionComplete = (newSession) => {
    const updated = [...sessions, newSession];
    setSessions(updated);
    localStorage.setItem('wifi_sessions', JSON.stringify(updated));
  };

  const handleInstallClick = async () => {
    if (deferredPrompt) {
      deferredPrompt.prompt();
      const { outcome } = await deferredPrompt.userChoice;
      if (outcome === 'accepted') {
        setShowInstallPrompt(false);
      }
      setDeferredPrompt(null);
    }
  };

  // Calculate today's duration
  const todayDuration = sessions
    .filter(s => new Date(s.date).toDateString() === new Date().toDateString())
    .reduce((acc, curr) => acc + curr.duration, 0);

  const formatDuration = (seconds) => {
    if (seconds > 60) return `${Math.round(seconds / 60)}m`;
    return `${seconds}s`;
  };

  return (
    <div className="flex flex-col min-h-screen pb-20"> {/* Padding for bottom nav */}

      {/* Header */}
      <div className="p-4 flex items-center justify-between sticky top-0 bg-black/80 backdrop-blur-md z-50 border-b border-white/5">
        <div className="flex items-center gap-2">
          <div className="w-8 h-8 rounded-lg bg-gradient-to-tr from-purple-500 to-pink-500 flex items-center justify-center shadow-lg shadow-purple-500/20">
            <Wifi size={18} className="text-white" />
          </div>
          <h1 className="text-xl font-bold bg-clip-text text-transparent bg-gradient-to-r from-white to-gray-400 m-0">
            WifiTracker
          </h1>
        </div>

        {showInstallPrompt && (
          <button onClick={handleInstallClick} className="btn-outline text-xs px-3 py-1 h-8 rounded-full border-purple-500 text-purple-400 animate-pulse">
            Install
          </button>
        )}
      </div>

      {/* Main Content */}
      <main className="flex-1 w-full max-w-md mx-auto">
        {activeTab === 'home' && (
          <div className="p-4 flex flex-col items-center justify-start gap-6 min-h-[60vh]">
            <Tracker onSessionComplete={handleSessionComplete} />

            <div className="w-full grid grid-cols-2 gap-4">
              <div className="bg-white/5 border border-white/10 p-4 rounded-2xl flex flex-col items-center justify-center backdrop-blur-sm">
                <span className="text-2xl font-bold text-white mb-1">
                  {formatDuration(todayDuration)}
                </span>
                <span className="text-xs text-gray-500 uppercase font-medium tracking-wider">Today</span>
              </div>
              <div className="bg-white/5 border border-white/10 p-4 rounded-2xl flex flex-col items-center justify-center backdrop-blur-sm">
                <span className="text-2xl font-bold text-white mb-1">{sessions.length}</span>
                <span className="text-xs text-gray-500 uppercase font-medium tracking-wider">Sessions</span>
              </div>
            </div>
          </div>
        )}

        {activeTab === 'stats' && <Dashboard sessions={sessions} currentSession={null} />}

        {activeTab === 'settings' && <SettingsView />}
      </main>

      {/* Bottom Navigation */}
      <nav className="nav-bar">
        <button
          onClick={() => setActiveTab('home')}
          className={`nav-item ${activeTab === 'home' ? 'active' : ''}`}
        >
          <Home size={24} strokeWidth={activeTab === 'home' ? 2.5 : 2} />
          <span>Track</span>
        </button>

        <button
          onClick={() => setActiveTab('stats')}
          className={`nav-item ${activeTab === 'stats' ? 'active' : ''}`}
        >
          <BarChart2 size={24} strokeWidth={activeTab === 'stats' ? 2.5 : 2} />
          <span>Stats</span>
        </button>

        <button
          onClick={() => setActiveTab('settings')}
          className={`nav-item ${activeTab === 'settings' ? 'active' : ''}`}
        >
          <Settings size={24} strokeWidth={activeTab === 'settings' ? 2.5 : 2} />
          <span>Settings</span>
        </button>
      </nav>
    </div>
  );
}

export default App;
