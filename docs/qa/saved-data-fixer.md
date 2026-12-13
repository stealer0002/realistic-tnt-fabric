# Existing dimension data resets on disk load

FalloutData.kt:88 and NuclearWinter.kt:52 at 9cec38c supplied null as
the factory data fix type. In 1.21.1 DimensionDataStorage.readTagFromDisk
invokes DataFixTypes.update on this value. A direct NBT codec round trip
misses that call. Loading an existing file can therefore fail and cause
computeIfAbsent to construct an empty field.

Write non-default winter and fallout values to DimensionDataStorage, save,
create a second storage instance for the same directory and read both keys.
Use DataFixTypes.LEVEL as in the original mod. The disk GameTest must return
the original values through the production factories without load errors.
