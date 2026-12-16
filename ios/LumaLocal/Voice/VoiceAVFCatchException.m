#import "VoiceAVFCatchException.h"

NSString * _Nullable LumaAVFCatchException(void (^ _Nonnull block)(void)) {
    @try {
        block();
    }
    @catch (NSException *exception) {
        NSString *name = exception.name ?: @"NSException";
        NSString *reason = exception.reason ?: @"(未给出原因)";
        return [NSString stringWithFormat:@"%@: %@", name, reason];
    }
    return nil;
}
