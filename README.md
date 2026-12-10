# Creating a JVM Language (Enkel)

- **Category:** Programming Language
- **Language:** Java (JDK 21 Standard Library only)
- **Built from:** [Build Your Own X](https://github.com/codecrafters-io/build-your-own-x) ([Build your own Programming Language](https://github.com/codecrafters-io/build-your-own-x#build-your-own-programming-language))
- **Specific Guide & Repo:** [Creating JVM Language (Enkel)](http://jakubdziworski.github.io/categories.html#Enkel-ref) by Jakub Dziworski ([JakubDziworski/Enkel-JVM-language](https://github.com/JakubDziworski/Enkel-JVM-language))

## Overview

A genuine compiler for the **Enkel** JVM language written from scratch in pure Java without ASM or external bytecode libraries. It lexes and parses Enkel source code, compiles it into a real binary **JVM `.class` file (`0xCAFEBABE`)**, and dynamically loads and executes the compiled class on the live JDK 21 Virtual Machine.

## What I Learned

- How binary JVM `.class` files are structured at the byte level (`0xCAFEBABE` magic header, 1-indexed constant pool, method descriptors, and `Code` attributes) without relying on ASM.
- How a stack-machine backend maps expressions, local variables, and function calls directly onto JVM opcodes like `iload`, `istore`, `imul`, and `invokestatic`.
- Why forward control-flow jumps in `if`/`else` blocks and `for` loops require emitting placeholder branch offsets first and backpatching signed 16-bit offsets once the target address is known.
- How a custom `ClassLoader` (`defineClass`) lets a host Java program load and execute freshly emitted bytecode in memory.

## Key Modules & Architecture

- **Lexer & Recursive-Descent Parser:** Supports Enkel classes, functions with return annotations (`-> int`), `var` declarations, `print` statements, `if`/`else` conditionals, `for i from a to b` loops, recursion, and arithmetic/comparison expressions.
- **`ConstantPool` & `CodeBuilder`:** Serializes UTF-8, Class, String, Integer, NameAndType, Fieldref, and Methodref constant pool entries and emits raw JVM opcodes (`iconst`, `bipush`, `ldc`, `iload`/`istore`, `iinc`, `iadd`/`imul`, `if_icmp*`, `goto`, `invokestatic`, `invokevirtual`, `ireturn`, `return`) with backpatched relative branch offsets.
- **Native Execution (`InMemoryClassLoader`):** Defines the generated `.class` byte array inside the running JVM (`defineClass`) and invokes `EnkelDemo.main` and `EnkelDemo.fact(6)` directly.

## How to Compile & Run

```bash
javac Main.java
java Main
```

Compiles `EnkelDemo` to raw JVM bytecode, prints the emitted instruction disassembly, executes `EnkelDemo.main` inside the host JVM, and verifies exact output (`"Hello..."`, `25`, `15`, `120`, and `fact(6) = 720`).
