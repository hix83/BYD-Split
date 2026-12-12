package ru.logunov.bydsplit;

/** Optional short pause between the wake name and command; never an unbounded conversation. */
final class SongWakeSession {
    private long until;
    String route(String text,long now){
        String command=SongWakeWord.command(text);
        if(command!=null){until=command.isEmpty()?now+5000:0;return command;}
        boolean pending=until>0&&now>=until-5000&&now<until;until=0;
        return pending?VoiceCommands.normalize(text):null;
    }
    long expires(){return until;}
    void clear(){until=0;}
}
