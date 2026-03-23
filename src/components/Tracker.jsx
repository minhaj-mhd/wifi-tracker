import React, { useState, useEffect, useRef } from 'react';
import { Play, Pause, Square, AlertCircle, Wifi, Lock, Battery, Plus } from 'lucide-react';
import { CapacitorWifi as WifiPlugin } from '@capgo/capacitor-wifi';
import { Capacitor, registerPlugin } from '@capacitor/core';
import { BatteryOptimization } from '@capawesome-team/capacitor-android-battery-optimization';
import { Network } from '@capacitor/network';

// Register our custom native plugin
const TimeTracker = registerPlugin('TimeTracker');

const Tracker = ({ onSessionComplete }) => {
    const [isTracking, setIsTracking] = useState(false);
    const [elapsed, setElapsed] = useState(0);
    const [targetWifi, setTargetWifi] = useState(localStorage.getItem('lastTargetWifi') || '');
    const [trackedSSID, setTrackedSSID] = useState(null);
    const [currentSSID, setCurrentSSID] = useState(null);
    const [connectionType, setConnectionType] = useState('unknown');
    const [isPaused, setIsPaused] = useState(false);
    const [isBatteryOptimized, setIsBatteryOptimized] = useState(false);
    const [statusMessage, setStatusMessage] = useState('');

    const pollRef = useRef(null);

    // On mount: check if a session was already running (e.g. app reopened after kill)
    useEffect(() => {
        const init = async () => {
            // Check battery optimization
            if (Capacitor.isNativePlatform()) {
                try {
                    const result = await BatteryOptimization.isBatteryOptimizationEnabled();
                    setIsBatteryOptimized(result.enabled);
                } catch (e) { }
            }

            // Check if native service has an active session
            if (Capacitor.isNativePlatform()) {
                try {
                    const status = await TimeTracker.getStatus();
                    if (status.isTracking) {
                        setIsTracking(true);
                        setIsPaused(status.isPaused);
                        setTrackedSSID(status.trackedSSID);
                        setTargetWifi(status.trackedSSID);
                        setElapsed(status.elapsed);
                        setStatusMessage('Session restored!');
                    }
                } catch (e) {
                    console.log('Native TimeTracker not available (likely web)', e);
                }
            }
        };
        init();
    }, []);

    // Poll the native service every second for the current elapsed time
    useEffect(() => {
        if (isTracking && Capacitor.isNativePlatform()) {
            pollRef.current = setInterval(async () => {
                try {
                    const status = await TimeTracker.getStatus();
                    setElapsed(status.elapsed);
                    setIsPaused(status.isPaused);

                    // Also update connection display
                    const ssid = await getCurrentSSID();
                    setCurrentSSID(ssid);
                    setConnectionType(ssid ? 'wifi' : 'offline');

                    // Auto-pause/resume based on SSID
                    if (!ssid || ssid !== status.trackedSSID) {
                        if (!status.isPaused) {
                            await TimeTracker.pauseTracking();
                            setStatusMessage('Paused: WiFi disconnected or changed');
                        }
                    } else {
                        if (status.isPaused && status.trackedSSID === ssid) {
                            // Only auto-resume if it was auto-paused (we can check via no manual pause flag)
                            await TimeTracker.resumeTracking();
                            setStatusMessage('Resumed: Back on ' + ssid);
                        }
                    }
                } catch (e) { }
            }, 1000);
        } else if (isTracking && !Capacitor.isNativePlatform()) {
            // Web fallback: simple JS timer
            pollRef.current = setInterval(() => {
                setElapsed(prev => isPaused ? prev : prev + 1);
            }, 1000);
        }
        return () => clearInterval(pollRef.current);
    }, [isTracking, isPaused]);

    // Listen for network changes to trigger immediate SSID check
    useEffect(() => {
        if (!isTracking) return;
        let listener;
        const setup = async () => {
            try {
                listener = await Network.addListener('networkStatusChange', async () => {
                    const ssid = await getCurrentSSID();
                    setConnectionType(ssid ? 'wifi' : 'offline');
                });
            } catch (e) { }
        };
        setup();
        return () => { if (listener) listener.remove(); };
    }, [isTracking]);

    // Scan SSID on idle (not tracking) to show current wifi
    useEffect(() => {
        if (isTracking) return;
        const scan = async () => {
            const ssid = await getCurrentSSID();
            if (ssid) {
                setTargetWifi(ssid);
                setCurrentSSID(ssid);
                setConnectionType('wifi');
            } else {
                setConnectionType('offline');
                setCurrentSSID(null);
            }
        };
        scan();
        const id = setInterval(scan, 3000);
        return () => clearInterval(id);
    }, [isTracking]);

    const getCurrentSSID = async () => {
        if (Capacitor.isNativePlatform()) {
            try {
                const result = await WifiPlugin.getSsid();
                return result.ssid?.replace(/"/g, '') || null;
            } catch (e) {
                return null;
            }
        }
        return null;
    };

    const handleStart = async () => {
        const ssid = Capacitor.isNativePlatform() ? await getCurrentSSID() : targetWifi;
        if (!ssid) {
            alert('Please connect to WiFi first!');
            return;
        }

        setTrackedSSID(ssid);
        setTargetWifi(ssid);
        localStorage.setItem('lastTargetWifi', ssid);

        if (Capacitor.isNativePlatform()) {
            try {
                await TimeTracker.startTracking({ ssid });
            } catch (e) {
                console.error('Failed to start native tracker', e);
            }
        }

        setElapsed(0);
        setIsPaused(false);
        setIsTracking(true);
        setStatusMessage('Tracking started');
    };

    const handlePause = async () => {
        if (isPaused) return;
        if (Capacitor.isNativePlatform()) {
            try { await TimeTracker.pauseTracking(); } catch (e) { }
        }
        setIsPaused(true);
        setStatusMessage('Paused manually');
    };

    const handleResume = async () => {
        if (!isPaused) return;
        if (Capacitor.isNativePlatform()) {
            try { await TimeTracker.resumeTracking(); } catch (e) { }
        }
        setIsPaused(false);
        setStatusMessage('Resumed');
    };

    const handleAddTime = async (minutes) => {
        const seconds = minutes * 60;
        if (Capacitor.isNativePlatform()) {
            try {
                await TimeTracker.addTime({ seconds });
                // Immediately refresh elapsed to feel responsive
                const status = await TimeTracker.getStatus();
                setElapsed(status.elapsed);
            } catch (e) {
                console.error('Failed to add time', e);
            }
        } else {
            setElapsed(prev => prev + seconds);
        }
        setStatusMessage(`Added ${minutes} minutes`);
        // Clear message after a few seconds
        setTimeout(() => setStatusMessage(''), 3000);
    };

    const handleStop = async () => {
        let finalElapsed = elapsed;

        if (Capacitor.isNativePlatform()) {
            try {
                const status = await TimeTracker.getStatus();
                finalElapsed = status.elapsed;
                await TimeTracker.stopTracking();
            } catch (e) { }
        }

        const session = {
            id: Date.now(),
            wifi: trackedSSID || targetWifi,
            duration: finalElapsed,
            date: new Date().toISOString()
        };

        onSessionComplete(session);

        setIsTracking(false);
        setIsPaused(false);
        setTrackedSSID(null);
        setElapsed(0);
        setStatusMessage('Session saved!');
    };

    const openBatterySettings = async () => {
        if (Capacitor.isNativePlatform()) {
            await BatteryOptimization.openBatteryOptimizationSettings();
        }
    };

    const formatTime = (seconds) => {
        const h = Math.floor(seconds / 3600);
        const m = Math.floor((seconds % 3600) / 60);
        const s = seconds % 60;
        return `${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}`;
    };

    return (
        <div className="flex flex-col items-center w-full">
            {isBatteryOptimized && (
                <div onClick={openBatterySettings} className="w-full bg-yellow-500/20 border border-yellow-500/50 p-2 rounded mb-4 flex items-center gap-2 cursor-pointer">
                    <Battery size={16} className="text-yellow-500" />
                    <span className="text-yellow-200 text-xs">⚠️ Tap to disable Battery Saver for reliable tracking</span>
                </div>
            )}

            <div className={`status-badge mb-6 ${connectionType === 'wifi' ? 'text-green-400' : 'text-yellow-500'}`}>
                <div className={`status-dot ${connectionType === 'wifi' ? 'active' : ''}`} />
                <span>{connectionType.toUpperCase()}</span>
            </div>

            <div className="card glass-card w-full text-center relative overflow-hidden">
                <div className="absolute top-0 left-0 w-full h-1 bg-gradient-to-r from-purple-500 to-pink-500 opacity-20"></div>

                <h2 className="text-gray-400 text-sm uppercase tracking-wider mb-2">Current Session</h2>

                <div className={`timer ${isTracking && !isPaused ? 'pulse' : 'opacity-50'}`}>
                    {formatTime(elapsed)}
                </div>

                {statusMessage ? (
                    <p className="text-xs text-gray-500 mt-1 mb-2">{statusMessage}</p>
                ) : null}

                <div className="mt-4">
                    {!isTracking ? (
                        <div className="w-full text-center">
                            {Capacitor.isNativePlatform() ? (
                                <div className="mb-4">
                                    <div className="text-gray-400 text-xs mb-1">CONNECTED TO</div>
                                    <div className="text-xl font-bold text-white flex items-center justify-center gap-2">
                                        <Wifi size={24} className="text-purple-500" />
                                        {targetWifi || 'Scanning...'}
                                    </div>
                                </div>
                            ) : (
                                <input
                                    type="text"
                                    value={targetWifi}
                                    onChange={(e) => setTargetWifi(e.target.value)}
                                    placeholder="Enter WiFi Name"
                                    className="input-field text-center mb-4"
                                />
                            )}
                            <button onClick={handleStart} className="btn w-full">
                                <Play size={20} fill="currentColor" />
                                Start Tracking
                            </button>
                        </div>
                    ) : (
                        <div className="flex flex-col gap-3">
                            <div className="text-lg font-medium text-white mb-2 flex items-center justify-center gap-2">
                                <Lock size={14} className="text-green-400" />
                                {trackedSSID || targetWifi}
                            </div>
                            {Capacitor.isNativePlatform() && connectionType !== 'wifi' && (
                                <div className="bg-red-500/20 text-red-200 text-xs p-2 rounded mb-2">
                                    ⚡ Waiting for reconnect to: <strong>{trackedSSID}</strong>
                                </div>
                            )}

                            {Capacitor.isNativePlatform() && connectionType === 'wifi' && currentSSID !== trackedSSID && (
                                <div className="bg-orange-500/20 text-orange-200 text-xs p-2 rounded mb-2">
                                    ⚠️ Wrong WiFi: <strong>{currentSSID || 'Unknown'}</strong><br />
                                    <span className="opacity-70">Paused until you return to <strong>{trackedSSID}</strong></span>
                                </div>
                            )}
                            <div className="flex gap-2">
                                {isPaused ? (
                                    <button onClick={handleResume} className="btn flex-1 bg-green-600">
                                        <Play size={20} /> Resume
                                    </button>
                                ) : (
                                    <button onClick={handlePause} className="btn flex-1 bg-yellow-600/20 text-yellow-500">
                                        <Pause size={20} /> Pause
                                    </button>
                                )}
                                <button onClick={handleStop} className="btn flex-1 bg-red-600/20 text-red-500">
                                    <Square size={20} fill="currentColor" /> Stop
                                </button>
                            </div>

                            <div className="flex gap-2 mt-1">
                                <button onClick={() => handleAddTime(5)} className="btn-outline flex-1 text-[10px] py-1 h-8 rounded-xl border-white/10 text-gray-400 hover:text-white hover:border-white/30 transition-all flex items-center justify-center gap-1">
                                    <Plus size={12} /> 5 Min
                                </button>
                                <button onClick={() => handleAddTime(10)} className="btn-outline flex-1 text-[10px] py-1 h-8 rounded-xl border-white/10 text-gray-400 hover:text-white hover:border-white/30 transition-all flex items-center justify-center gap-1">
                                    <Plus size={12} /> 10 Min
                                </button>
                                <button onClick={() => handleAddTime(30)} className="btn-outline flex-1 text-[10px] py-1 h-8 rounded-xl border-white/10 text-gray-400 hover:text-white hover:border-white/30 transition-all flex items-center justify-center gap-1">
                                    <Plus size={12} /> 30 Min
                                </button>
                            </div>
                            {isPaused && (
                                <div className="flex items-center justify-center gap-2 text-yellow-500 text-xs mt-2">
                                    <AlertCircle size={14} />
                                    <span>Paused</span>
                                </div>
                            )}
                        </div>
                    )}
                </div>
            </div>
        </div>
    );
};

export default Tracker;
