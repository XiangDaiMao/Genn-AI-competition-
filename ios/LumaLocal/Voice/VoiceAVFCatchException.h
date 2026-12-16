#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

/// 在 Objective-C 的 @try/@catch 中执行一段 AVFoundation 调用。
/// AVFoundation 在格式不匹配、无输入设备、音频会话异常时抛的是 NSException，
/// Swift 的 do/catch 只能接 Swift Error，未接住的 NSException 会直接 SIGABRT。
/// 无异常时返回 nil；捕获到异常时返回「异常名: 原因」，由 Swift 侧转成 UI 错误提示。
NSString * _Nullable LumaAVFCatchException(void (^ _Nonnull block)(void));

NS_ASSUME_NONNULL_END
