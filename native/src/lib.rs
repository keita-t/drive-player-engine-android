//! The native half of the Kotlin API (`library/`).
//!
//! Calls go both ways, and each way has one door:
//!
//! - Kotlin calls the functions of `Native.kt`, which are in [`native`].
//! - The engine calls its host through the methods of `Bridge.kt`, which are called from [`host`] and from nowhere else.
//!   Everything a host implements (its bytes, its output, its observer) is behind that one class, so a program that
//!   renames or removes what it thinks is unused has to spare nothing but these two.

mod host;
mod native;
