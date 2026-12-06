import unittest
from protocol import encode, decode, validate_command

class ProtocolTests(unittest.TestCase):
    def setUp(self):
        self.key="01"*32
        self.command=dict(v=1,device=1,area=1,seq=2,expires=110,action="ON",duration=10,threshold=30,enabled=False)
    def test_roundtrip(self):
        self.assertEqual(self.command,decode(self.key,encode(self.key,self.command)))
        validate_command(self.command,1,1,1,100)
    def test_wrong_key(self):
        with self.assertRaises(ValueError): decode("02"*32,encode(self.key,self.command))
    def test_modified_payload(self):
        data=encode(self.key,self.command).replace(b'"mac": "',b'"mac": "0')
        with self.assertRaises(ValueError): decode(self.key,data)
    def test_replay_and_reboot_high_water_mark(self):
        with self.assertRaises(ValueError): validate_command(self.command,1,1,2,100)
    def test_expired(self):
        with self.assertRaises(ValueError): validate_command(self.command,1,1,1,110)
    def test_wrong_area(self):
        with self.assertRaises(ValueError): validate_command(self.command,1,2,1,100)
    def test_wrong_device(self):
        with self.assertRaises(ValueError): validate_command(self.command,2,1,1,100)
    def test_excessive_duration(self):
        self.command['duration']=301
        with self.assertRaises(ValueError): validate_command(self.command,1,1,1,100)
    def test_boolean_is_not_device_id(self):
        self.command['device']=True
        with self.assertRaises(ValueError): validate_command(self.command,1,1,1,100)
    def test_nonfinite_threshold(self):
        self.command['threshold']=float('nan')
        with self.assertRaises(ValueError): validate_command(self.command,1,1,1,100)

if __name__=='__main__': unittest.main()
