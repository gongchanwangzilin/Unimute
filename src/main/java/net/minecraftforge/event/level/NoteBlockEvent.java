package net.minecraftforge.event.level;

import com.google.common.base.Preconditions;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_2766;
import net.minecraftforge.eventbus.api.Cancelable;

/**
 * 音符盒事件族（对标 Forge 1.20.1 / 47.4.28 的 {@code net/minecraftforge/event/level/NoteBlockEvent}）。
 *
 * <p><b>上游版本与形状</b>：{@code forge-1.20.1-47.4.28-universal.jar}，逐类 {@code javap -p -s -v -c} 抄。
 * 五个类：基类 {@code NoteBlockEvent}（{@code protected} 构造器）、{@code Change}（{@code @Cancelable}）、
 * {@code Play}（{@code @Cancelable}）、枚举 {@code Note} 与 {@code Octave}。
 *
 * <p><b>实现了</b>：全部成员与上游同描述符。三处语义逐字节照上游字节码，不是照印象：
 * <ol>
 *   <li>{@code getNote()} = {@code Note.fromId(noteId)}、{@code getOctave()} = {@code Octave.fromId(noteId)}，
 *       两者吃的是同一个 {@code noteId}（不是两个字段）；</li>
 *   <li>{@code Note.fromId} 是 {@code values[id % 12]}，{@code Octave.fromId} 是
 *       {@code id < 12 ? LOW : id == 24 ? HIGH : MID}——注意 {@code HIGH} 只对应 24 这一个值，
 *       不是「≥24 就是 HIGH」；</li>
 *   <li>{@code setNote(note, octave)} 先 {@code checkArgument(octave != HIGH || note == F_SHARP, "Octave.HIGH is only valid for Note.F_SHARP!")}，
 *       再写 {@code note.ordinal() + octave.ordinal() * 12}。这条断言与这句原文都是上游的，改一个字模组侧看到的异常就不一样。</li>
 * </ol>
 *
 * <p><b>没实现</b>：无。派发点在 {@code ForgeEventFactory} 那一侧（{@code NoteBlock} 被右键/踩踏时），
 * 本族只承载数据与那两个可取消标记。
 */
public class NoteBlockEvent extends BlockEvent {

    private int noteId;

    protected NoteBlockEvent(class_1937 level, class_2338 pos, class_2680 state, int note) {
        super(level, pos, state);
        this.noteId = note;
    }

    public Note getNote() {
        return Note.fromId(noteId);
    }

    public Octave getOctave() {
        return Octave.fromId(noteId);
    }

    /** 原版那个 0–24 的音高编号，未经拆分。 */
    public int getVanillaNoteId() {
        return noteId;
    }

    public void setNote(Note note, Octave octave) {
        Preconditions.checkArgument(octave != Octave.HIGH || note == Note.F_SHARP,
                "Octave.HIGH is only valid for Note.F_SHARP!");
        this.noteId = note.ordinal() + octave.ordinal() * 12;
    }

    /**
     * 音符被改（右键调音）：{@code oldNote}/{@code oldOctave} 是改之前那一格。
     *
     * <p>构造器第二个 {@code int} 是<b>旧</b>编号、第三个是<b>新</b>编号；上游 base 存新值，
     * 两个旧值单独两格。这两个字段在构造时就算好（{@code Note.fromId} / {@code Octave.fromId}），
     * 不是惰性、也不是「拿新的当旧的」。
     */
    @Cancelable
    public static class Change extends NoteBlockEvent {

        private final Note oldNote;
        private final Octave oldOctave;

        public Change(class_1937 level, class_2338 pos, class_2680 state, int oldNote, int newNote) {
            super(level, pos, state, newNote);
            this.oldNote = Note.fromId(oldNote);
            this.oldOctave = Octave.fromId(oldNote);
        }

        public Note getOldNote() {
            return oldNote;
        }

        public Octave getOldOctave() {
            return oldOctave;
        }
    }

    /** 音符盒发声：{@code instrument} 可被监听者改写（上游就是可写字段 + setter）。 */
    @Cancelable
    public static class Play extends NoteBlockEvent {

        private class_2766 instrument;

        public Play(class_1937 level, class_2338 pos, class_2680 state, int note, class_2766 instrument) {
            super(level, pos, state, note);
            this.instrument = instrument;
        }

        public class_2766 getInstrument() {
            return instrument;
        }

        public void setInstrument(class_2766 instrument) {
            this.instrument = instrument;
        }
    }

    /**
     * 十二个音名，顺序即上游 {@code $VALUES} 顺序（{@code F_SHARP} 是 0）。
     *
     * <p>顺序必须是这一个：{@code fromId} 按 {@code id % 12} 直接下标取元素，顺序错了就是每个音都差半音，
     * 而编译期不会有任何提示。
     */
    public enum Note {
        F_SHARP,
        G,
        G_SHARP,
        A,
        A_SHARP,
        B,
        C,
        C_SHARP,
        D,
        D_SHARP,
        E,
        F;

        static Note fromId(int id) {
            return values()[id % 12];
        }
    }

    /** 三个八度。{@code HIGH} 只有 {@code F_SHARP} 这一个音（见 {@link #setNote(Note, Octave)} 的断言）。 */
    public enum Octave {
        LOW,
        MID,
        HIGH;

        static Octave fromId(int id) {
            return id < 12 ? LOW : id == 24 ? HIGH : MID;
        }
    }
}
