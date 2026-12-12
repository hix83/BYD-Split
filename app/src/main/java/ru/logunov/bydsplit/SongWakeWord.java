package ru.logunov.bydsplit;

/** Only an address at the start of a complete utterance opens a command. No ambient cloud audio. */
final class SongWakeWord {
    private static final String[] NAMES = {"сонг", "сон", "сонь", "сунь", "сун", "сунг", "song"};

    static String command(String utterance){
        if(utterance==null)return null;
        String s=VoiceCommands.normalize(utterance.replace("\u0301", "").replaceAll("[:—–]", " "));
        for(String name:NAMES){
            if(s.equals(name))return "";
            if(s.startsWith(name+" "))return s.substring(name.length()+1).trim();
        }
        return null;
    }
}
