package Web;

import Model.*;
import Model.BonusContracts.*;
import Model.ExtraContracts.*;
import Model.LearningContracts.*;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Strict JSON for public transport DTOs. Never serializes model entities or Java objects. */
public final class OnlineJsonCodec {
    private static final int MAX_TEXT = 1_048_576, MAX_DEPTH = 48, MAX_ITEMS = 10_000;
    private static final Set<Class<?>> RECORDS = Set.of(
            PlayerSpec.class, SessionSpec.class, Command.class, Result.class,
            CellDto.class, TokenDto.class, PlayerDto.class, RollDto.class, LastRollDto.class, SaveStatusDto.class, MoveDto.class,
            QuestionDto.class, AnswerDto.class, PendingDto.class, GameEvent.class, GameSnapshot.class,
            BoardPosition.class, OnlineRoomService.LobbySpec.class, OnlineRoomService.JoinReceipt.class,
            OnlineRoomService.RoomSnapshot.class, OnlineRoomService.ReplayPage.class, WebProfileSessionService.ProfileReceipt.class,
            Profile.class, Achievement.class, PracticeSnapshot.class, PracticeResult.class,
            TutorialState.class, TournamentMatch.class, TournamentSnapshot.class,
            SourceRef.class, TopicStats.class, LearningReport.class, TutorRequest.class, TutorReply.class,
            AccessProfile.class);
    private static final Set<String> HTTP_RECORDS = Set.of("CreateRoom", "JoinRoom", "Ready", "LobbyUpdate",
            "Pause", "RegisterProfile", "PracticeStart", "PracticeAnswer", "PracticeNext", "TutorialStepRequest", "TutorialReceipt",
            "TournamentStart", "TournamentJoin", "Empty", "ErrorResponse");

    public String encode(Object dto) {
        StringBuilder out = new StringBuilder();
        write(out, dto, 0);
        if (out.length() > MAX_TEXT) throw new IllegalArgumentException("JSON response exceeds limit.");
        return out.toString();
    }

    public <T> T decode(String json, Class<T> expectedType) {
        if (expectedType == null || !supportedTarget(expectedType)) throw invalid();
        return expectedType.cast(convert(parseTree(json), expectedType, 0));
    }

    /** Parse bounded JSON for outbound integrations; HTTP DTO decoding remains allowlisted. */
    Object parseTree(String json) {
        if (json == null || json.length() > MAX_TEXT) throw new IllegalArgumentException("Invalid JSON size.");
        Parser parser = new Parser(json);
        Object value = parser.value(0);
        if (value == null) throw invalid();
        parser.space();
        if (parser.position != json.length()) throw invalid();
        return value;
    }

    private static boolean supportedTarget(Class<?> type) {
        return allowed(type) || type == String.class || type == UUID.class || type == Instant.class
                || type == Boolean.class || type == Integer.class || type == Long.class
                || type == Double.class || type.isEnum();
    }

    private static boolean allowed(Class<?> type) {
        return RECORDS.contains(type) || type.isRecord() && type.getEnclosingClass() != null
                && type.getEnclosingClass().getName().equals("Web.OnlineServer") && HTTP_RECORDS.contains(type.getSimpleName());
    }

    private static void write(StringBuilder out, Object value, int depth) {
        depth(depth);
        if (value == null) out.append("null");
        else if (value instanceof String || value instanceof UUID || value instanceof Instant || value instanceof Enum<?>)
            quote(out, value instanceof Enum<?> e ? e.name() : value.toString());
        else if (value instanceof Boolean) out.append(value);
        else if (value instanceof Number n) {
            if (n instanceof Double d && !Double.isFinite(d) || n instanceof Float f && !Float.isFinite(f))
                throw invalid();
            if (!(n instanceof Integer || n instanceof Long || n instanceof Double || n instanceof Float
                    || n instanceof Short || n instanceof Byte || n instanceof BigDecimal)) throw invalid();
            out.append(n);
        } else if (value instanceof Collection<?> list) {
            if (list.size() > MAX_ITEMS) throw invalid();
            out.append('['); boolean first = true;
            for (Object item : list) { if (!first) out.append(','); first = false; write(out,item,depth+1); }
            out.append(']');
        } else if (value instanceof Map<?,?> map) {
            if (map.size() > MAX_ITEMS) throw invalid();
            out.append('{'); boolean first = true;
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) throw invalid();
                if (!first) out.append(','); first = false;
                quote(out,key); out.append(':'); write(out,entry.getValue(),depth+1);
            }
            out.append('}');
        } else if (allowed(value.getClass())) {
            out.append('{'); boolean first = true;
            for (RecordComponent component : value.getClass().getRecordComponents()) {
                if (!first) out.append(','); first = false;
                quote(out,component.getName()); out.append(':');
                try { write(out,component.getAccessor().invoke(value),depth+1); }
                catch (ReflectiveOperationException e) { throw invalid(); }
            }
            out.append('}');
        } else throw new IllegalArgumentException("Unsupported transport type.");
        if (out.length() > MAX_TEXT) throw invalid();
    }

    private static void quote(StringBuilder out, String text) {
        if (text.length() > MAX_TEXT - out.length() - 2) throw invalid();
        out.append('"');
        for (int i=0;i<text.length();i++) {
            if (out.length() >= MAX_TEXT - 1) throw invalid();
            char c=text.charAt(i);
            switch(c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 32 || c=='<' || c=='>' || c=='&' || Character.isSurrogate(c)) {
                        if (Character.isHighSurrogate(c) && (i+1==text.length() || !Character.isLowSurrogate(text.charAt(i+1)))
                                || Character.isLowSurrogate(c) && (i==0 || !Character.isHighSurrogate(text.charAt(i-1)))) throw invalid();
                        out.append(String.format(Locale.ROOT,"\\u%04x",(int)c));
                    } else out.append(c);
                }
            }
            if (out.length() >= MAX_TEXT) throw invalid();
        }
        out.append('"');
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static Object convert(Object value, Type target, int level) {
        depth(level);
        if (target instanceof ParameterizedType p) {
            if (!(value instanceof List<?> list) || p.getActualTypeArguments().length != 1) throw invalid();
            List<Object> contents = new ArrayList<>();
            for (Object item : list) {
                if (item == null) throw invalid();
                contents.add(convert(item,p.getActualTypeArguments()[0],level+1));
            }
            if (p.getRawType() == List.class) return List.copyOf(contents);
            if (p.getRawType() == Set.class) {
                Set<Object> set = Set.copyOf(contents);
                if (set.size()!=contents.size()) throw invalid();
                return set;
            }
            throw invalid();
        }
        if (!(target instanceof Class<?> type)) throw invalid();
        if (value == null) {
            if (type.isPrimitive()) throw invalid();
            return null;
        }
        if (type == String.class && value instanceof String) return value;
        if ((type == boolean.class || type == Boolean.class) && value instanceof Boolean) return value;
        if (value instanceof BigDecimal n) {
            try {
                if (type == int.class || type == Integer.class) return n.intValueExact();
                if (type == long.class || type == Long.class) return n.longValueExact();
                if (type == double.class || type == Double.class) {
                    double d=n.doubleValue(); if (!Double.isFinite(d)) throw invalid(); return d;
                }
            } catch (ArithmeticException e) { throw invalid(); }
        }
        if (value instanceof String s) {
            try {
                if (type == UUID.class) {
                    UUID id=UUID.fromString(s); if (!id.toString().equalsIgnoreCase(s)) throw invalid(); return id;
                }
                if (type == Instant.class) return Instant.parse(s);
                if (type.isEnum()) return Enum.valueOf((Class<? extends Enum>)type,s);
            } catch (RuntimeException e) { throw invalid(); }
        }
        if (allowed(type) && value instanceof Map<?,?> map) {
            RecordComponent[] fields=type.getRecordComponents();
            // Support only the exact legacy snapshot shapes. Partial schemas
            // and unknown fields remain invalid.
            boolean legacySnapshot = type == GameSnapshot.class
                    && !map.containsKey("lastRoll") && !map.containsKey("saveStatus");
            boolean legacyRoom = type == OnlineRoomService.RoomSnapshot.class
                    && !map.containsKey("lobbyLocked");
            if (map.size() != fields.length - (legacySnapshot ? 2 : 0) - (legacyRoom ? 1 : 0)) throw invalid();
            Object[] args=new Object[fields.length]; Class<?>[] signature=new Class<?>[fields.length];
            for(int i=0;i<fields.length;i++) {
                RecordComponent field=fields[i];
                boolean missingLegacyLock = legacyRoom && field.getName().equals("lobbyLocked");
                if (!map.containsKey(field.getName()) && !missingLegacyLock && !(legacySnapshot
                        && (field.getName().equals("lastRoll") || field.getName().equals("saveStatus"))))
                    throw invalid();
                args[i]=missingLegacyLock ? false : convert(map.get(field.getName()),field.getGenericType(),level+1);
                signature[i]=field.getType();
            }
            try { return type.getConstructor(signature).newInstance(args); }
            catch (ReflectiveOperationException | RuntimeException e) { throw invalid(); }
        }
        throw invalid();
    }
    private static void depth(int n) { if (n>MAX_DEPTH) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid JSON payload."); }

    private static final class Parser {
        private final String input; private int position;
        Parser(String input) { this.input=input; }
        void space() { while(position<input.length() && " \t\r\n".indexOf(input.charAt(position))>=0) position++; }
        boolean take(char c) { space(); if(position<input.length() && input.charAt(position)==c){position++;return true;}return false; }
        void expect(char c) { if(!take(c)) throw invalid(); }
        Object value(int level) {
            depth(level); space(); if(position>=input.length()) throw invalid();
            char c=input.charAt(position);
            if(c=='"') return string();
            if(c=='{') {
                position++; Map<String,Object> map=new LinkedHashMap<>();
                if(take('}')) return map;
                do { space(); String key=string(); expect(':'); if(map.containsKey(key)||map.size()>=MAX_ITEMS) throw invalid();
                    map.put(key,value(level+1)); } while(take(','));
                expect('}');return map;
            }
            if(c=='[') {
                position++; List<Object> list=new ArrayList<>();
                if(take(']'))return list;
                do { if(list.size()>=MAX_ITEMS)throw invalid();list.add(value(level+1)); }while(take(','));
                expect(']');return list;
            }
            for(String literal:List.of("true","false","null")) if(input.startsWith(literal,position)) {
                position+=literal.length();return literal.equals("null")?null:Boolean.valueOf(literal);
            }
            return number();
        }
        String string() {
            if(position>=input.length()||input.charAt(position++)!='"') throw invalid();
            StringBuilder text=new StringBuilder();
            while(position<input.length()) {
                char c=input.charAt(position++);
                if(c=='"') {
                    for(int i=0;i<text.length();i++) {
                        char ch=text.charAt(i);
                        if(Character.isHighSurrogate(ch)) { if(++i>=text.length()||!Character.isLowSurrogate(text.charAt(i))) throw invalid(); }
                        else if(Character.isLowSurrogate(ch)) throw invalid();
                    }
                    return text.toString();
                }
                if(c<32)throw invalid();
                if(c!='\\'){text.append(c);continue;}
                if(position>=input.length())throw invalid();
                switch(input.charAt(position++)) {
                    case '"','\\','/' -> text.append(input.charAt(position-1));
                    case 'b' -> text.append('\b'); case 'f' -> text.append('\f');
                    case 'n' -> text.append('\n'); case 'r' -> text.append('\r'); case 't' -> text.append('\t');
                    case 'u' -> {
                        if(position+4>input.length()) throw invalid();
                        String hex=input.substring(position,position+4);
                        if(!hex.matches("[0-9A-Fa-f]{4}"))throw invalid();
                        text.append((char)Integer.parseInt(hex,16));position+=4;
                    }
                    default -> throw invalid();
                }
            }
            throw invalid();
        }
        BigDecimal number() {
            int start=position;
            if(position<input.length()&&input.charAt(position)=='-')position++;
            if(position>=input.length())throw invalid();
            if(input.charAt(position)=='0')position++;
            else { if(input.charAt(position)<'1'||input.charAt(position)>'9')throw invalid(); digits(); }
            if(position<input.length()&&input.charAt(position)=='.'){position++;digits();}
            if(position<input.length()&&"eE".indexOf(input.charAt(position))>=0){
                position++;if(position<input.length()&&"+-".indexOf(input.charAt(position))>=0)position++;digits();
            }
            if(position-start>128)throw invalid();
            try { BigDecimal value=new BigDecimal(input.substring(start,position));if(Math.abs((long)value.scale())>1024)throw invalid();return value; }
            catch(NumberFormatException e){throw invalid();}
        }
        void digits(){int start=position;while(position<input.length()&&input.charAt(position)>='0'&&input.charAt(position)<='9')position++;if(start==position)throw invalid();}
    }
}
