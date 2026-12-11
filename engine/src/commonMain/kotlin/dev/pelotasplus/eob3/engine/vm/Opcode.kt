package dev.pelotasplus.eob3.engine.vm

/** The interpreter's instructions; an instruction's byte is its ordinal here. */
enum class Opcode {
    BRT, BRF, BRA, CASE, PUSH, DUP, NOT, SETB, NEG, ADD, SUB, MUL, DIV, MOD, EXP, BAND, BOR, XOR, BNOT,
    SHL, SHR, LT, LE, EQ, NE, GE, GT, INC, DEC, SHTC, INTC, LNGC, RCRS, CALL, SEND, PASS, JSR, RTS, AIM, AIS,
    LTBA, LTWA, LTDA, LETA, LAB, LAW, LAD, SAB, SAW, SAD, LABA, LAWA, LADA, SABA, SAWA, SADA, LEAA,
    LSB, LSW, LSD, SSB, SSW, SSD, LSBA, LSWA, LSDA, SSBA, SSWA, SSDA, LESA,
    LXB, LXW, LXD, SXB, SXW, SXD, LXBA, LXWA, LXDA, SXBA, SXWA, SXDA, LEXA, SXAS, LECA, SOLE, END, BRK,
}
