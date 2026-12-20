package nz.co.fordwalls.route;

/** Planning clock, not a logbook. Loading and driving both count as work. */
public final class JourneyClock {
    public static final int MAX_WORK_SECONDS=330*60;
    public static final int MIN_REST_SECONDS=30*60;
    private long time;
    private int continuousWork, dailyWork;
    public JourneyClock(long departureEpochSeconds,int workedSinceBreak,int workedToday) {
        if(workedSinceBreak<0||workedSinceBreak>MAX_WORK_SECONDS||workedToday<workedSinceBreak||workedToday>13*3600)
            throw new IllegalArgumentException("Check work already completed");
        time=departureEpochSeconds;continuousWork=workedSinceBreak;dailyWork=workedToday;
    }
    public long time(){return time;}
    public int continuousWork(){return continuousWork;}
    public int remainingWork(){return MAX_WORK_SECONDS-continuousWork;}
    public void work(int seconds) {
        if(seconds<0||seconds>remainingWork()) throw new IllegalArgumentException("A rest break is needed before this work");
        if((long)dailyWork+seconds>13*3600) throw new IllegalArgumentException("This plan exceeds thirteen hours of daily work");
        time+=seconds;continuousWork+=seconds;dailyWork+=seconds;
    }
    public void rest(int seconds) {
        if(seconds<MIN_REST_SECONDS) throw new IllegalArgumentException("A qualifying rest needs at least thirty uninterrupted minutes");
        time+=seconds;continuousWork=0;
    }
}
