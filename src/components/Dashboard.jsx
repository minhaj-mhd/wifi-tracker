import React, { useMemo } from 'react';
import { BarChart, Bar, ResponsiveContainer, XAxis, YAxis, Tooltip, CartesianGrid } from 'recharts';
import { Timer, History, Calendar } from 'lucide-react';

const Dashboard = ({ sessions, currentSession }) => {
    // Aggregate data by date
    const data = useMemo(() => {
        const map = new Map();
        sessions.forEach(s => {
            const date = new Date(s.date).toLocaleDateString('en-US', { weekday: 'short' });
            const current = map.get(date) || 0;
            map.set(date, current + s.duration);
        });

        const result = [];
        map.forEach((total, date) => {
            result.push({ name: date, time: Math.round(total / 60) }); // Convert to minutes
        });
        return result.slice(-7); // Last 7 sessions/days
    }, [sessions]);

    // Aggregate total minutes ever
    const totalMinutes = useMemo(() => {
        const totalSecs = sessions.reduce((acc, curr) => acc + curr.duration, 0);
        return Math.round(totalSecs / 60);
    }, [sessions]);

    // Last session
    const lastSession = sessions.length > 0 ? sessions[sessions.length - 1] : null;

    return (
        <div className="flex flex-col gap-6 p-4">
            {/* Overview Cards */}
            <div className="grid grid-cols-2 gap-4">
                <div className="card glass-card flex flex-col items-center justify-center p-4">
                    <Timer className="text-purple-400 mb-2" size={32} />
                    <div className="text-2xl font-bold text-white">{totalMinutes}</div>
                    <div className="text-xs text-gray-400 uppercase tracking-wider">Total Mins</div>
                </div>

                <div className="card glass-card flex flex-col items-center justify-center p-4">
                    <History className="text-pink-400 mb-2" size={32} />
                    <div className="text-2xl font-bold text-white">{sessions.length}</div>
                    <div className="text-xs text-gray-400 uppercase tracking-wider">Sessions</div>
                </div>
            </div>

            {/* Chart */}
            <div className="card w-full h-64 p-4 relative">
                <div className="flex items-center justify-between mb-4">
                    <h3 className="text-lg font-semibold text-white">Weekly Usage</h3>
                    <Calendar size={16} className="text-gray-500" />
                </div>
                <ResponsiveContainer width="100%" height="80%">
                    <BarChart data={data}>
                        <XAxis dataKey="name" stroke="#8884d8" fontSize={10} tickLine={false} axisLine={false} />
                        <Tooltip
                            contentStyle={{ background: '#1a1a1a', border: 'none', borderRadius: '8px' }}
                            itemStyle={{ color: '#fff' }}
                            cursor={{ fill: 'rgba(255,255,255,0.1)' }}
                        />
                        <Bar dataKey="time" fill="url(#colorUv)" radius={[4, 4, 0, 0]} barSize={20} />
                        <defs>
                            <linearGradient id="colorUv" x1="0" y1="0" x2="0" y2="1">
                                <stop offset="5%" stopColor="#8884d8" stopOpacity={0.8} />
                                <stop offset="95%" stopColor="#8884d8" stopOpacity={0} />
                            </linearGradient>
                        </defs>
                    </BarChart>
                </ResponsiveContainer>
            </div>

            {/* Recent Activity List */}
            <div className="mt-4">
                <h3 className="text-lg font-semibold text-white mb-4">Recent Sessions</h3>
                <div className="flex flex-col gap-3">
                    {sessions.slice().reverse().slice(0, 5).map((session) => (
                        <div key={session.id} className="flex items-center justify-between bg-white/5 p-3 rounded-xl border border-white/10">
                            <div className="flex flex-col">
                                <span className="font-medium text-white">{session.wifi || 'Unknown Network'}</span>
                                <span className="text-xs text-gray-500">{new Date(session.date).toLocaleString()}</span>
                            </div>
                            <div className="text-green-400 font-bold bg-green-400/10 px-2 py-1 rounded-lg text-sm">
                                {Math.ceil(session.duration / 60)}m
                            </div>
                        </div>
                    ))}
                    {sessions.length === 0 && (
                        <div className="text-center text-gray-500 py-4">No sessions yet.</div>
                    )}
                </div>
            </div>
        </div>
    );
};

export default Dashboard;
